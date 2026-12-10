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
    if ! cargo rustc --locked --release -p clash-ffi --target "$target" --lib --crate-type staticlib \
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
python3 - "$stage" "$package" <<'PY'
from pathlib import Path
import json
import shlex
import sys

stage = Path(sys.argv[1])
links = set()
libraries = set()
for log in stage.glob("*.log"):
    flags = next(line.split("native-static-libs:", 1)[1] for line in log.read_text().splitlines()
                 if "native-static-libs:" in line)
    args = iter(shlex.split(flags))
    for flag in args:
        if flag == "-framework":
            links.add(f'link framework "{next(args)}"')
        elif flag.startswith("-l"):
            libraries.add(flag[2:])
module = (stage / "WingsControllerFFI.modulemap").read_text()
directives = ['header "WingsCoreFFI.h"', *sorted(links), "export *"]
(stage / "headers/module.modulemap").write_text(module.replace("export *", "\n    ".join(directives)))
# Pass system libraries explicitly to both SwiftPM consumers and the link test.
# Apple's linker may skip an implicit library whose install name is versioned.
libraries = sorted(libraries)
settings = ", ".join(f".linkedLibrary({json.dumps(lib)})" for lib in libraries)
template = Path("../ios/Package.swift").read_text()
Path(sys.argv[2], "Package.swift").write_text(template.replace("/* native-static-libs */", settings))
(stage / "native-libraries.rsp").write_text("".join(f"-l{lib}\n" for lib in libraries))
PY
xcrun lipo -create "$target_dir/aarch64-apple-ios-sim/release/$archive" "$target_dir/x86_64-apple-ios/release/$archive" -output "$stage/$archive"
xcodebuild -create-xcframework -library "$device" -headers "$stage/headers" \
    -library "$stage/$archive" -headers "$stage/headers" -output "$package/WingsControllerFFI.xcframework"
# Compile the two Swift modules independently, as SwiftPM does, and link them
# against the single archive under Packet Tunnel extension restrictions.
sdk=$(xcrun --sdk iphoneos --show-sdk-path)
swiftc_ios() {
    xcrun --sdk iphoneos swiftc -sdk "$sdk" -target arm64-apple-ios15.0 \
        -application-extension -I "$stage/headers" -I "$stage" "$@"
}
for module in WingsController WingsCore; do
    swiftc_ios -parse-as-library -module-name "$module" -emit-object -emit-module \
        -emit-module-path "$stage/$module.swiftmodule" "$stage/$module.swift" -o "$stage/$module.o"
done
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
swiftc_ios -v -L "$sdk/usr/lib" "$stage/main.swift" "$stage/WingsController.o" "$stage/WingsCore.o" "$device" \
    @"$stage/native-libraries.rsp" -o "$stage/link-check"
mkdir -p "$out/WingsController"
ditto "$package" "$out/WingsController"
echo "$out/WingsController"
