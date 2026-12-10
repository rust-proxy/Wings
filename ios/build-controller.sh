#!/bin/sh
set -eu

cd "$(dirname "$0")/../uniffi"
command -v xcodebuild >/dev/null || { echo "Building the iOS XCFramework requires Xcode." >&2; exit 1; }
out="$(cd .. && pwd)/build/ios"
mkdir -p "$out"
stage=$(mktemp -d "$out/stage.XXXXXX")
trap 'rm -rf "$stage"' EXIT
package="$stage/WingsController"
mkdir -p "$stage/headers" "$package/Sources/WingsController" "$package/Sources/WingsCore"
target_dir=$(cargo metadata --locked --no-deps --format-version=1 | python3 -c 'import json,sys; print(json.load(sys.stdin)["target_directory"])')
export IPHONEOS_DEPLOYMENT_TARGET=15.0
export RUSTC_BOOTSTRAP=1
for target in aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios; do
    # Rust reports the system frameworks and libraries needed by the final Swift executable.
    # CI forces Cargo color on; an ANSI reset would become part of the last library name.
    if ! cargo rustc --color never --locked --release -p clash-ffi --target "$target" --lib --crate-type staticlib \
            -- --print native-static-libs >"$stage/$target.log" 2>&1; then
        cat "$stage/$target.log" >&2
        exit 1
    fi
done
archive=libclash_android_ffi.a
device="$target_dir/aarch64-apple-ios/release/$archive"
cargo run --locked -p uniffi-bindgen -- generate "$device" --language swift --no-format --metadata-no-deps --out-dir "$stage"
cp "$stage/WingsController.swift" "$package/Sources/WingsController/"
cp "$stage/WingsCore.swift" "$package/Sources/WingsCore/"
cp "$stage/WingsControllerFFI.h" "$stage/WingsCoreFFI.h" "$stage/headers/"
python3 - "$stage" <<'PY'
from pathlib import Path
import shlex
import sys

stage = Path(sys.argv[1])
links = set()
for log in stage.glob("*.log"):
    flags = next(line.split("native-static-libs:", 1)[1] for line in log.read_text().splitlines()
                 if "native-static-libs:" in line)
    args = iter(shlex.split(flags))
    for flag in args:
        if flag == "-framework":
            links.add(f'link framework "{next(args)}"')
        elif flag.startswith("-l"):
            links.add(f'link "{flag[2:]}"')
module = (stage / "WingsControllerFFI.modulemap").read_text()
directives = ['header "WingsCoreFFI.h"', *sorted(links), "export *"]
(stage / "headers/module.modulemap").write_text(module.replace("export *", "\n    ".join(directives)))
PY
xcrun lipo -create "$target_dir/aarch64-apple-ios-sim/release/$archive" "$target_dir/x86_64-apple-ios/release/$archive" -output "$stage/$archive"
xcodebuild -create-xcframework -library "$device" -headers "$stage/headers" \
    -library "$stage/$archive" -headers "$stage/headers" -output "$package/WingsControllerFFI.xcframework"
cp ../ios/Package.swift "$package/"
# Exercise the same device and simulator slices that SwiftPM consumers link.
swiftc_ios() {
    xcrun --sdk "$platform" swiftc -sdk "$sdk" -target "$triple" \
        -application-extension -I "$stage/headers" -I "$modules" "$@"
}
cat >"$stage/main.swift" <<'SWIFT'
import WingsController
import WingsCore

let _ = ClashController(socketPath: "/unused")
func checkLifecycle(profile: String, workDir: String) async throws {
    let core = try await startClash(profile: profile, workDir: workDir)
    core.shutdown()
    try await core.awaitStopped()
}
SWIFT
for triple in arm64-apple-ios15.0 arm64-apple-ios15.0-simulator x86_64-apple-ios15.0-simulator; do
    case "$triple" in
        *-simulator) platform=iphonesimulator; library="$stage/$archive" ;;
        *) platform=iphoneos; library="$device" ;;
    esac
    sdk=$(xcrun --sdk "$platform" --show-sdk-path)
    modules="$stage/$triple"
    mkdir -p "$modules"
    for module in WingsController WingsCore; do
        swiftc_ios -parse-as-library -module-name "$module" -emit-object -emit-module \
            -emit-module-path "$modules/$module.swiftmodule" "$stage/$module.swift" -o "$modules/$module.o"
    done
    swiftc_ios "$stage/main.swift" "$modules/WingsController.o" "$modules/WingsCore.o" "$library" -o "$modules/link-check"
done
mkdir -p "$out/WingsController"
ditto "$package" "$out/WingsController"
echo "$out/WingsController"
