#!/usr/bin/env bash
# Build a separate, disposable share target using only the installed SDK.
set -euo pipefail
src=$(dirname "$(realpath "$0")")
tools="$ANDROID_HOME/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac --release 11 -cp "$jar" -d "$out" "$src/Receiver.java"
"$tools/d8" --min-api 24 --lib "$jar" --output "$out" "$out/test/lilyflower/receiver/Receiver.class"
"$tools/aapt2" link -I "$jar" --manifest "$src/AndroidManifest.xml" -o "$out/probe.apk"
zip -jq "$out/probe.apk" "$out/classes.dex"
keytool -genkeypair -keystore "$out/probe.p12" -alias probe -storepass ephemeral \
  -keyalg RSA -validity 2 -dname "CN=Disposable Share Test"
"$tools/apksigner" sign --ks "$out/probe.p12" --ks-pass pass:ephemeral --v4-signing-enabled false \
  --out "$1" "$out/probe.apk"
