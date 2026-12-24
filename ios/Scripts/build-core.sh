#!/bin/bash
# Builds the Rust core (rust/zalo-ios) for whatever Xcode is building: the app target's "Build the Rust core" phase.
set -euo pipefail

# Xcode runs scripts with a short PATH; rustup installs here.
export PATH="$HOME/.cargo/bin:$PATH"
if ! command -v cargo >/dev/null; then
    echo "error: Rust is not installed. Get it from https://rustup.rs and build again."
    exit 1
fi

# The build scripts of Rust crates run on this Mac, not on the iPhone whose SDK Xcode set here. For the iPhone code,
# cargo finds the right SDK by itself.
unset SDKROOT

profile=debug
options=()
if [ "$CONFIGURATION" != Debug ]; then
    profile=release
    options=(--release)
fi

libraries=()
for arch in $ARCHS; do
    case "$PLATFORM_NAME-$arch" in
        iphoneos-arm64) target=aarch64-apple-ios ;;
        iphonesimulator-arm64) target=aarch64-apple-ios-sim ;;
        iphonesimulator-x86_64) target=x86_64-apple-ios ;;
        *) echo "error: The Rust core can't be built for $PLATFORM_NAME on $arch."; exit 1 ;;
    esac
    if command -v rustup >/dev/null; then
        rustup target add "$target"
    fi
    cargo build --manifest-path "$SRCROOT/../rust/Cargo.toml" --package zalo-ios --target "$target" ${options[@]+"${options[@]}"}
    libraries+=("$SRCROOT/../rust/target/$target/$profile/libzalo_ios.a")
done

mkdir -p "$RUST_LIBRARY_DIR"
lipo -create "${libraries[@]}" -output "$RUST_LIBRARY_DIR/libzalo_ios.a"
