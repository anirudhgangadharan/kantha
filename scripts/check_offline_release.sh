#!/usr/bin/env bash
set -euo pipefail
project=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$project"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
test -n "$sdk" || { echo 'Set ANDROID_HOME to the Android SDK.' >&2; exit 1; }
tools="$sdk/build-tools/35.0.0"
./gradlew --offline clean assembleOfflineDebug assembleConnectedDebug testOfflineDebugUnitTest testConnectedDebugUnitTest
for flavor in offline connected; do
  apk="app/build/outputs/apk/$flavor/debug/app-$flavor-debug.apk"
  "$tools/apksigner" verify "$apk"
  "$tools/zipalign" -c -P 16 4 "$apk"
  "$tools/aapt" dump badging "$apk" | grep "^native-code: 'arm64-v8a'"
  permissions=$("$tools/aapt" dump permissions "$apk")
  internet=$(printf '%s\n' "$permissions" | awk '/android.permission.INTERNET/ { print "yes" }')
  if [ "$flavor" = offline ]; then test -z "$internet"; else test "$internet" = yes; fi
  python3 - "$flavor" "$apk" <<'PYTHON'
import hashlib
import sys
from zipfile import ZipFile

expected = {
    "assets/models/en-ru-uk.tzf.gz.pack": "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
    "assets/models/silero_vad.onnx.gz.pack": "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
} if sys.argv[1] == "offline" else {}
with ZipFile(sys.argv[2]) as apk:
    payloads = {name for name in apk.namelist() if name.removesuffix(".pack").removesuffix(".gz").endswith(
        (".wav", ".pcm", ".safetensors", ".tzf", ".onnx")
    )}
    assert payloads == expected.keys(), payloads
    for name, digest in expected.items():
        with apk.open(name) as stream:
            assert hashlib.file_digest(stream, "sha256").hexdigest() == digest, name
PYTHON
  python3 -c 'import hashlib,sys; p=sys.argv[1]; print(hashlib.file_digest(open(p,"rb"),"sha256").hexdigest(),p)' "$apk"
done
