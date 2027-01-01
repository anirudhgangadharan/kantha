#!/usr/bin/env python3
"""Score a local multilingual Whisper model without exporting speech or transcripts."""

import argparse
from collections import defaultdict
import json
from pathlib import Path
import re
import resource
import subprocess
import time
import unicodedata


def words(text):
    text = unicodedata.normalize("NFC", text).casefold()
    return "".join(
        char if unicodedata.category(char)[0] in "LMN" else " "
        for char in text if char not in "\u200c\u200d"
    ).split()


def edit_distance(expected, actual):
    previous = list(range(len(actual) + 1))
    for i, reference in enumerate(expected, 1):
        current = [i]
        for j, hypothesis in enumerate(actual, 1):
            current.append(min(previous[j] + 1, current[-1] + 1,
                               previous[j - 1] + (reference != hypothesis)))
        previous = current
    return previous[-1]


def kannada_chars(tokens):
    return [char for token in tokens for char in token if "\u0c80" <= char <= "\u0cff"]


def latin_words(tokens):
    return re.findall(r"[a-z]+", " ".join(tokens))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path, help="Downloaded CTranslate2 model directory")
    parser.add_argument("manifest", type=Path, help="Local JSON array of clip records")
    parser.add_argument("--threads", type=int, default=1)
    args = parser.parse_args()
    if not args.model.is_dir() or args.threads < 1:
        parser.error("Provide a local model directory and a positive thread count")
    clips = json.loads(args.manifest.read_text(encoding="utf-8"))
    if not clips:
        parser.error("The manifest must contain clips")

    from faster_whisper import WhisperModel
    import numpy as np

    load_started = time.perf_counter()
    model = WhisperModel(str(args.model), device="cpu", compute_type="int8",
                         cpu_threads=args.threads, local_files_only=True)
    load_seconds = time.perf_counter() - load_started
    for language in (None, "kn"):
        totals = defaultdict(lambda: defaultdict(float))
        for clip in clips:
            audio_path = args.manifest.parent / clip["audio"]
            pcm = subprocess.check_output([
                "ffmpeg", "-nostdin", "-loglevel", "error", "-i", str(audio_path),
                "-vn", "-ac", "1", "-ar", "16000", "-f", "f32le", "pipe:1",
            ])
            audio = np.frombuffer(pcm, dtype="<f4")
            reference = words(clip["reference"])
            if not audio.size or not reference:
                parser.error("Every clip needs audio and a nonempty reference")
            start = time.perf_counter()
            segments, _ = model.transcribe(audio, language=language, task="transcribe",
                                           beam_size=4, temperature=0.0, max_new_tokens=96,
                                           without_timestamps=True, condition_on_previous_text=False)
            hypothesis = words(" ".join(segment.text for segment in segments))
            group = totals[clip["group"]]
            group["clips"] += 1
            group["seconds"] += audio.size / 16000
            group["elapsed"] += time.perf_counter() - start
            for name, select in (
                ("wer", lambda tokens: tokens),
                ("kannada_cer", kannada_chars),
                ("latin_word_error", latin_words),
            ):
                expected = select(reference)
                group[name + "_units"] += len(expected)
                group[name + "_edits"] += edit_distance(expected, select(hypothesis))
        for name, group in sorted(totals.items()):
            result = {
                "mode": language or "auto",
                "group": name,
                "clips": int(group["clips"]),
                "rtf": round(group["elapsed"] / group["seconds"], 3),
            }
            for metric in ("wer", "kannada_cer", "latin_word_error"):
                count = group[metric + "_units"]
                result[metric] = round(group[metric + "_edits"] / count, 3) if count else None
            print(json.dumps(result), flush=True)
    print(json.dumps({"load_seconds": round(load_seconds, 3),
                      "peak_rss_kib": resource.getrusage(resource.RUSAGE_SELF).ru_maxrss}))


if __name__ == "__main__":
    main()
