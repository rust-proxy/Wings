#!/bin/sh
set -eu

cd "$(dirname "$0")/../uniffi"
command -v xcodebuild >/dev/null || { echo "Building the iOS XCFramework requires Xcode." >&2; exit 1; }
out="$(cd .. && pwd)/build/ios"
mkdir -p "$out"
stage=$(mktemp -d "$out/stage.XXXXXX")
trap 'rm -rf "$stage"' EXIT
package="$stage/WingsController"
mkdir -p "$stage/headers" "$package/Sources/WingsController"
target_dir=$(cargo metadata --locked --no-deps --format-version=1 | python3 -c 'import json,sys; print(json.load(sys.stdin)["target_directory"])')
export IPHONEOS_DEPLOYMENT_TARGET=15.0
for target in aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios; do
    cargo rustc --locked --release -p wings-controller --target "$target" --lib --crate-type staticlib
done
archive=libwings_controller.a
device="$target_dir/aarch64-apple-ios/release/$archive"
cargo run --locked -p uniffi-bindgen -- generate "$device" --language swift --no-format --metadata-no-deps --out-dir "$stage"
cp "$stage/WingsController.swift" "$package/Sources/WingsController/"
cp "$stage/WingsControllerFFI.h" "$stage/headers/"
cp "$stage/WingsControllerFFI.modulemap" "$stage/headers/module.modulemap"
xcrun lipo -create "$target_dir/aarch64-apple-ios-sim/release/$archive" "$target_dir/x86_64-apple-ios/release/$archive" -output "$stage/$archive"
xcodebuild -create-xcframework -library "$device" -headers "$stage/headers" \
    -library "$stage/$archive" -headers "$stage/headers" -output "$package/WingsControllerFFI.xcframework"
cp ../ios/Package.swift "$package/"
# Link the generated async wrapper and native archive under extension API restrictions.
printf '%s\n' 'let _ = ClashController(socketPath: "/unused")' > "$stage/main.swift"
xcrun --sdk iphoneos swiftc -sdk "$(xcrun --sdk iphoneos --show-sdk-path)" -target arm64-apple-ios15.0 \
    -application-extension -I "$stage/headers" "$stage/WingsController.swift" "$stage/main.swift" "$device" -o "$stage/link-check"
mkdir -p "$out/WingsController"
ditto "$package" "$out/WingsController"
echo "$out/WingsController"
