#!/usr/bin/env python3
"""Plan or run a private TinyASR Zipformer adaptation with the upstream recipe."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import shlex
import subprocess
import sys
import wave

from prepare_dataset import validate, summary

CHECKPOINT_SHA256 = "e5c47d158af0c31fe0dde7471876b967f6b0cadb99964caa9e2e3108dc72f461"
CHECKPOINT_BYTES = 264887600
LANGUAGES = "en,ru,uk"


def commands(snapshot, dataset, work, steps, icefall):
    train = snapshot / "train"
    model = snapshot / "checkpoints/float32/en-ru-uk"
    train_cuts = work / "train_cuts.jsonl.gz"
    dev_cuts = work / "dev_cuts.jsonl.gz"
    mix = work / "mix.json"
    python = sys.executable
    prepare = [python, str(train / "prepare_cuts.py"), "--lang", "en"]
    fit = [
        python, str(train / "run.py"), "--config", str(train / "recipes/zipformer_tdt.json"),
        "--exp-dir", str(work / "finetune"), "--tok-dir", str(model / "tokenizer"),
        "--mix", str(mix), "--dev", str(dev_cuts), "--init", str(model / "model.safetensors"),
        "--langs", LANGUAGES, "--start-step", "1000", "--end-step", str(1000 + steps),
        "--cooldown", str(max(1, steps // 3)), "--max-duration", "60",
        "--save-every", str(min(steps, 100)),
    ]
    if icefall is not None:
        fit += ["--icefall-root", str(icefall)]
    return [
        prepare + ["--input", str(dataset / "train.jsonl"), "--out-cuts", str(train_cuts), "--out-mix", str(mix)],
        prepare + ["--input", str(dataset / "dev.jsonl"), "--out-cuts", str(dev_cuts)],
        fit,
    ]


def verify_pairs(dataset):
    rows, seconds = validate(dataset, dataset / "dataset.tsv")
    report = summary(rows, seconds)
    if not report["pilot_ready"] or not report["pairs"]["test"]:
        raise ValueError("Prepare the private pilot with separate train, dev and test splits.")
    for split in ("train", "dev", "test"):
        manifest = dataset / f"{split}.jsonl"
        expected = [(item, path, text, digest) for item, group, path, text, digest, _, _ in rows if group == split]
        actual = []
        with manifest.open(encoding="utf-8") as stream:
            for line in stream:
                row = json.loads(line)
                actual.append((row["id"], (dataset / row["audio"]).resolve(), row["text"], row["pcm_sha256"]))
        if actual != expected:
            raise ValueError(f"{split} audio or labels differ from the verified export.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path, help="Local pinned Telegram TinyASR snapshot")
    parser.add_argument("dataset", type=Path, help="Export from prepare_dataset.py")
    parser.add_argument("work", type=Path, help="New private experiment directory")
    parser.add_argument("--icefall-root", type=Path)
    parser.add_argument("--steps", type=int, default=1, help="Fine-tuning steps after initialization")
    parser.add_argument("--verify-data", action="store_true", help="Verify an extracted phone or workstation export")
    parser.add_argument("--train", action="store_true", help="Run locally on CUDA. Default prints the commands only.")
    parser.add_argument("--export-checkpoint", type=Path, help="Export a trusted checkpoint from this experiment")
    args = parser.parse_args()
    snapshot, dataset, work = (path.resolve() for path in (args.snapshot, args.dataset, args.work))
    if args.steps < 1 or sum(map(bool, (args.train, args.export_checkpoint, args.verify_data))) > 1:
        parser.error("Use positive steps and choose verification, training or export.")
    try:
        if args.export_checkpoint:
            checkpoint = args.export_checkpoint.resolve()
            if not checkpoint.is_relative_to(work / "finetune") or not checkpoint.is_file():
                raise ValueError("Choose a checkpoint created in this private experiment.")
            output = work / "candidate.tzf"
            compressed = output.with_suffix(".tzf.gz")
            if output.exists() or compressed.exists():
                raise ValueError("Candidate already exists.")
            env = dict(os.environ, V5_LANGS=LANGUAGES)
            command = [sys.executable, str(snapshot / "train/support/export_tzf2.py"), str(checkpoint),
                str(snapshot / "checkpoints/float32/en-ru-uk/tokenizer"), str(output),
                "all=4g64,join=8,dec=8,embed=8"]
            subprocess.run(command, check=True, env=env)
            import gzip
            import shutil
            with output.open("rb") as source, compressed.open("xb") as destination:
                with gzip.GzipFile(filename="", fileobj=destination, mode="wb", mtime=0) as archive:
                    shutil.copyfileobj(source, archive)
            with compressed.open("rb") as stream:
                print("Candidate SHA-256 " + hashlib.file_digest(stream, "sha256").hexdigest())
            return

        plan = commands(snapshot, dataset, work, args.steps, args.icefall_root)
        if not args.train and not args.verify_data:
            for command in plan[:-1]:
                print(shlex.join(command))
            print(shlex.join(plan[-1] + ["--dry-run"]))
            return
        verify_pairs(dataset)
        if args.verify_data:
            print("Verified train, dev and test audio, labels and split boundaries.")
            return
        checkpoint = snapshot / "checkpoints/float32/en-ru-uk/model.safetensors"
        with checkpoint.open("rb") as stream:
            if checkpoint.stat().st_size != CHECKPOINT_BYTES or hashlib.file_digest(stream, "sha256").hexdigest() != CHECKPOINT_SHA256:
                raise ValueError("Original float32 checkpoint verification failed.")
        subprocess.run([sys.executable, "-c", "import torch; assert torch.cuda.is_available()"], check=True)
        work.mkdir(parents=True, exist_ok=False)
        for command in plan:
            subprocess.run(command, check=True)
    except (OSError, EOFError, KeyError, TypeError, ValueError, wave.Error, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Private adaptation stopped: {error}\n")


if __name__ == "__main__":
    main()
