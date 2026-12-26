#!/usr/bin/env bash
set -eu -o pipefail
cd "$(dirname "$0")/../core-engine"
out="$PWD/../build/native/${1:?Use android or linux}"
export CARGO_TARGET_DIR="$PWD/target"
mkdir -p "$out"

if [[ $1 == linux ]]; then
    cargo build --release --locked
    cp target/release/liblilyflower_core.so "$out/"
    exit
fi
[[ $1 == android ]] || exit 2
ndk="${ANDROID_NDK_ROOT:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/ndk/28.2.13676358}"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [[ ! -x $tools/llvm-ar ]]; then
    echo "Install NDK 28.2.13676358 and set ANDROID_HOME or ANDROID_NDK_ROOT." >&2
    exit 1
fi
for abi in ${LILY_ABIS:-arm64-v8a armeabi-v7a x86_64}; do
    case $abi in
        arm64-v8a) target=aarch64-linux-android; cc=aarch64-linux-android ;;
        armeabi-v7a) target=armv7-linux-androideabi; cc=armv7a-linux-androideabi ;;
        x86_64) target=x86_64-linux-android; cc=x86_64-linux-android ;;
        *) echo "Unknown Android ABI: $abi" >&2; exit 2 ;;
    esac
    name=${target//-/_}
    compiler="$tools/${cc}24-clang"
    env "CC_$name=$compiler" "AR_$name=$tools/llvm-ar" \
        "CARGO_TARGET_${name^^}_LINKER=$compiler" \
        RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
        cargo build --locked --release --target "$target"
    mkdir -p "$out/$abi"
    cp "target/$target/release/liblilyflower_core.so" "$out/$abi/"
done
