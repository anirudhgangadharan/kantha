#!/usr/bin/env python3
"""Validate or explicitly export a user-owned PocketFlow dataset on a private machine."""

import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
import shutil
import tempfile
import wave

SPLITS = ("train", "dev", "test")
REQUIRED = ("id", "split", "session", "prompt", "file", "text")


def validate(root, manifest):
    """Return verified dataset rows and split durations. No output is written."""
    root = root.resolve()
    seen_ids, seen_audio, sessions, prompts = set(), set(), {}, {}
    rows, seconds = [], dict.fromkeys(SPLITS, 0.0)
    with manifest.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t")
        if reader.fieldnames != list(REQUIRED):
            raise ValueError("Expected TSV columns id, split, session, prompt, file, text.")
        for line, row in enumerate(reader, 2):
            if None in row or any(not (row.get(column) or "").strip() for column in REQUIRED):
                raise ValueError(f"Missing or extra data on row {line}.")
            item_id, split, session, prompt, filename, text = (
                row[k].strip() for k in REQUIRED
            )
            if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", item_id) or item_id in seen_ids or split not in SPLITS:
                raise ValueError(f"Invalid or duplicate ID or split on row {line}.")
            if not re.search(r"\w", text):
                raise ValueError(f"No transcribed words on row {line}.")
            source = (root / filename).resolve()
            if not source.is_relative_to(root) or not source.is_file() or Path(filename).is_absolute():
                raise ValueError(f"Audio is missing or outside the clips directory on row {line}.")
            with wave.open(str(source), "rb") as wav:
                if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getcomptype()) != (1, 2, 16000, "NONE"):
                    raise ValueError(f"Audio must be mono 16 kHz PCM16 WAV on row {line}.")
                frames = wav.getnframes()
                if not 8000 <= frames <= 480000:
                    raise ValueError(f"Audio must be between 0.5 and 30 seconds on row {line}.")
                digest = hashlib.sha256()
                remaining = frames
                while remaining:
                    chunk = wav.readframes(min(remaining, 16000))
                    if len(chunk) == 0 or len(chunk) % 2:
                        raise ValueError(f"Audio is truncated on row {line}.")
                    digest.update(chunk)
                    remaining -= len(chunk) // 2
            fingerprint = digest.hexdigest()
            if fingerprint in seen_audio:
                raise ValueError(f"Duplicate audio content on row {line}.")
            for index, token in ((sessions, session.casefold()), (prompts, "id:" + prompt.casefold()),
                                 (prompts, "text:" + " ".join(re.findall(r"\w+", text.casefold())))):
                if token in index and index[token] != split:
                    raise ValueError(f"Session, prompt or reference overlaps a split on row {line}.")
                index[token] = split
            seen_ids.add(item_id)
            seen_audio.add(fingerprint)
            seconds[split] += frames / 16000
            rows.append((item_id, split, source, text, fingerprint, session, prompt))
    if not rows:
        raise ValueError("Dataset has no pairs.")
    return rows, seconds


def export(rows, seconds, destination):
    """Stage an explicit export beside the destination, then publish the complete directory."""
    destination = destination.resolve()
    if destination.exists():
        raise ValueError("Choose a new export directory.")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent, prefix=".pocketflow-stage-") as directory:
        stage = Path(directory) / "export"
        (stage / "audio").mkdir(parents=True)
        with (stage / "dataset.tsv").open("w", encoding="utf-8", newline="") as manifest:
            writer = csv.writer(manifest, delimiter="\t", lineterminator="\n")
            writer.writerow(REQUIRED)
            for item_id, split, _, text, _, session, prompt in rows:
                writer.writerow((item_id, split, session, prompt, f"audio/{item_id}.wav", text))
        for split in SPLITS:
            with (stage / f"{split}.jsonl").open("w", encoding="utf-8") as manifest:
                for item_id, item_split, source, text, digest, _, _ in rows:
                    if item_split != split:
                        continue
                    relative = f"audio/{item_id}.wav"
                    copied = stage / relative
                    shutil.copyfile(source, copied)
                    with wave.open(str(copied)) as wav:
                        if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getcomptype()) != (1, 2, 16000, "NONE"):
                            raise ValueError("Audio format changed during export. Nothing was published.")
                        check = hashlib.sha256()
                        for block in iter(lambda: wav.readframes(16000), b""):
                            check.update(block)
                    if check.hexdigest() != digest:
                        raise ValueError("Audio changed during export. Nothing was published.")
                    manifest.write(json.dumps({
                        "id": item_id, "audio": relative, "text": text, "pcm_sha256": digest,
                    }, ensure_ascii=False) + "\n")
        (stage / "summary.json").write_text(json.dumps(summary(rows, seconds), indent=2) + "\n", encoding="utf-8")
        stage.rename(destination)


def summary(rows, seconds):
    return {
        "pairs": {split: sum(item[1] == split for item in rows) for split in SPLITS},
        "minutes": {split: round(duration / 60, 3) for split, duration in seconds.items()},
        "pilot_ready": seconds["train"] >= 1800 and seconds["dev"] >= 300,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("clips", type=Path)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--export", type=Path, help="Explicitly copy the listed pairs to a new private directory")
    args = parser.parse_args()
    try:
        rows, seconds = validate(args.clips, args.manifest)
        if args.export:
            export(rows, seconds, args.export)
        print(json.dumps(summary(rows, seconds), indent=2))
    except (OSError, EOFError, wave.Error, ValueError) as error:
        parser.exit(1, f"Dataset verification failed: {error}\n")


if __name__ == "__main__":
    main()
