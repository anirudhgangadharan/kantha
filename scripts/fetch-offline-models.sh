#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
destination="$project/model-bundle/models"
revision=0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239
base="https://huggingface.co/TelegramMessenger/TinyASR/resolve/$revision/models"
mkdir -p "$destination"
staging=$(mktemp -d "$destination/.fetch.XXXXXX")
trap 'rm -f -- "$staging/en-ru-uk.tzf.gz" "$staging/silero_vad.onnx.gz"; rmdir -- "$staging"' EXIT

fetch() {
    local filename=$1 expected=$2
    curl --fail --location --retry 2 --output "$staging/$filename" "$base/$filename"
    printf '%s  %s\n' "$expected" "$filename" | (cd "$staging" && sha256sum --check)
}

fetch en-ru-uk.tzf.gz 5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53
fetch silero_vad.onnx.gz 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13
mv -- "$staging/en-ru-uk.tzf.gz" "$staging/silero_vad.onnx.gz" "$destination/"
