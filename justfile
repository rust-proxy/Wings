[positional-arguments]
[script('sh')]
generate-bindings *cargo_args:
  set -eu
  android_api=$(sed -n 's/^wingsMinSdk=//p' gradle.properties | tr -d '\r')
  test -n "$android_api"
  cd rust
  bindings_libs=$(mktemp -d)
  trap 'rm -rf "$bindings_libs"' EXIT
  (
    ndk_env=$(cargo ndk-env -t arm64-v8a --platform "$android_api")
    eval "$ndk_env"
    cargo ndk -t arm64-v8a --platform "$android_api" -o "$bindings_libs" build "$@" -p wings-android \
      --config "target.aarch64-linux-android.rustflags=['-Lnative=$CARGO_NDK_SYSROOT_LIBS_PATH/$android_api','-Lnative=$CARGO_NDK_SYSROOT_LIBS_PATH']"
  )
  cargo run "$@" -p wings-bindgen generate \
    --library "$bindings_libs/arm64-v8a/libwings_core.so" \
    --config android-bindings.toml --language kotlin \
    --out-dir ../android-bindings/src/main/java

build:
  ./gradlew assembleDebug

# Build the standalone KernelSU ZIP for all supported ABIs.
module:
  ./gradlew :android-app:packageKernelSuModule

# Build an arm64-only debug APK for a physical phone.
phone:
  ./gradlew -PphoneArm64=true :android-app:assembleDebug

[positional-arguments]
[script("uv", "run", "--no-project", "python")]
test-emulator *args:
  import runpy
  runpy.run_path("traffic-test/emulator", run_name="__main__")

# Build the core and controller Swift package for iOS devices and simulators (macOS + Xcode).
ios-controller:
  sh ios/build-controller.sh
