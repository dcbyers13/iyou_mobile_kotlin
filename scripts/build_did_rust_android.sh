#!/usr/bin/env bash
#
# build_did_rust_android.sh - SEC-003 UniFFI Android Builder for iyou_mobile_kotlin
# Pinned upstream commit: 1a7034a0965d53eeced6d1b1ff384de587ac9e0c
#

set -euo pipefail

export PATH="$HOME/.cargo/bin:/usr/local/bin:/opt/local/bin:/usr/bin:/bin:/usr/sbin:/sbin:$PATH"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
PINNED_COMMIT="1a7034a0965d53eeced6d1b1ff384de587ac9e0c"
CRATE_DIR="$REPO_ROOT/rust/did_rust_uniffi"
APP_JAVA_DIR="$REPO_ROOT/app/src/main/java"
JNILIBS_DIR="$REPO_ROOT/app/src/main/jniLibs"

echo "=== 1. Checking SEC-003 did_rust Commit Pin ==="
if [ ! -d "$REPO_ROOT/vendor/did_rust" ]; then
    echo "ERROR: vendor/did_rust not found. Please ensure vendor/did_rust is cloned/checked out." >&2
    exit 1
fi

RESOLVED_COMMIT="$(git -C "$REPO_ROOT/vendor/did_rust" rev-parse HEAD)"
if [ "$RESOLVED_COMMIT" != "$PINNED_COMMIT" ]; then
    echo "ERROR: vendor/did_rust commit mismatch! Expected: $PINNED_COMMIT, Got: $RESOLVED_COMMIT" >&2
    exit 1
fi
echo "Verified: vendor/did_rust is pinned to $PINNED_COMMIT"

echo "=== 2. Generating Kotlin UniFFI Bindings ==="
mkdir -p "$APP_JAVA_DIR"
(
    cd "$CRATE_DIR"
    if [ -x "target/debug/uniffi-bindgen" ]; then
        ./target/debug/uniffi-bindgen generate src/did_rust_uniffi.udl --language kotlin --out-dir "$APP_JAVA_DIR"
    else
        cargo run --bin uniffi-bindgen generate src/did_rust_uniffi.udl --language kotlin --out-dir "$APP_JAVA_DIR"
    fi
)
echo "Kotlin bindings successfully generated in $APP_JAVA_DIR/uniffi/did_rust_uniffi/did_rust_uniffi.kt"

echo "=== 3. Inspecting Android NDK for Cross-Compilation ==="
NDK_DIR=""
if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_NDK_HOME" ]; then
    NDK_DIR="$ANDROID_NDK_HOME"
elif [ -n "${ANDROID_NDK_ROOT:-}" ] && [ -d "$ANDROID_NDK_ROOT" ]; then
    NDK_DIR="$ANDROID_NDK_ROOT"
elif [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk" ]; then
    LATEST_NDK="$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$LATEST_NDK" ] && [ -d "$LATEST_NDK" ]; then
        NDK_DIR="$LATEST_NDK"
    fi
elif [ -d "$HOME/Library/Android/sdk/ndk" ]; then
    LATEST_NDK="$(find "$HOME/Library/Android/sdk/ndk" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$LATEST_NDK" ] && [ -d "$LATEST_NDK" ]; then
        NDK_DIR="$LATEST_NDK"
    fi
fi

if [ -z "$NDK_DIR" ]; then
    echo "Notice: Android NDK not detected in standard locations."
    echo "Pre-generated Kotlin UniFFI bindings are installed."
    echo "To cross-compile jniLibs (.so files), install Android NDK r26+ via Android Studio SDK Manager or:"
    echo "  \$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager --install 'ndk;27.0.12077973'"
    echo "and re-run this script."
    exit 0
fi

echo "Using Android NDK: $NDK_DIR"
HOST_OS="darwin-x86_64"
if [[ "$OSTYPE" == "linux"* ]]; then
    HOST_OS="linux-x86_64"
fi
TOOLCHAIN_BIN="$NDK_DIR/toolchains/llvm/prebuilt/$HOST_OS/bin"
API_LEVEL="26"

if [ ! -d "$TOOLCHAIN_BIN" ]; then
    echo "Warning: Toolchain bin directory $TOOLCHAIN_BIN not found. Skipping native .so build."
    exit 0
fi

mkdir -p "$JNILIBS_DIR/arm64-v8a" "$JNILIBS_DIR/x86_64"

echo "Building target aarch64-linux-android (arm64-v8a)..."
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TOOLCHAIN_BIN/aarch64-linux-android${API_LEVEL}-clang"
export CC_aarch64_linux_android="$TOOLCHAIN_BIN/aarch64-linux-android${API_LEVEL}-clang"
export AR_aarch64_linux_android="$TOOLCHAIN_BIN/llvm-ar"
(
    cd "$CRATE_DIR"
    cargo build --release --target aarch64-linux-android
    cp "target/aarch64-linux-android/release/libdid_rust_uniffi.so" "$JNILIBS_DIR/arm64-v8a/libdid_rust_uniffi.so"
)

echo "Building target x86_64-linux-android (x86_64)..."
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$TOOLCHAIN_BIN/x86_64-linux-android${API_LEVEL}-clang"
export CC_x86_64_linux_android="$TOOLCHAIN_BIN/x86_64-linux-android${API_LEVEL}-clang"
export AR_x86_64_linux_android="$TOOLCHAIN_BIN/llvm-ar"
(
    cd "$CRATE_DIR"
    cargo build --release --target x86_64-linux-android
    cp "target/x86_64-linux-android/release/libdid_rust_uniffi.so" "$JNILIBS_DIR/x86_64/libdid_rust_uniffi.so"
)

echo "=== Android jniLibs successfully built ==="
ls -lh "$JNILIBS_DIR"/arm64-v8a/*.so "$JNILIBS_DIR"/x86_64/*.so
