#!/usr/bin/env bash
set -euo pipefail
variant=${1:?build variant}
readelf=( "${ANDROID_NDK_HOME:?}"/toolchains/llvm/prebuilt/*/bin/llvm-readelf* )
apks=( android-app/build/outputs/apk/"$variant"/*-universal-"$variant"*.apk )
[[ ${#apks[@]} == 1 && -f "${apks[0]}" ]] || { echo "Expected one universal APK" >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -f "$work/packed.so"; rmdir "$work"' EXIT
mkdir -p build
manifest="build/native-symbols-$variant.txt"
git rev-parse HEAD > "$manifest"
build_id() { "${readelf[0]}" -n "$1" | awk '/Build ID:/ {print $3}'; }
verify_lib() {
  local abi=$1 lib=$2 symbols=$3

  unzip -p "${apks[0]}" "lib/$abi/$lib" > "$work/packed.so"
  id=$(build_id "$symbols")
  [[ -n "$id" && "$id" == "$(build_id "$work/packed.so")" ]] || { echo "Missing or mismatched build ID for $abi" >&2; exit 1; }
  sections=$("${readelf[0]}" -SW "$symbols")
  [[ "$sections" == *".debug_line "* ]] || { echo "Missing line tables for $abi" >&2; exit 1; }
  packed_sections=$("${readelf[0]}" -SW "$work/packed.so")
  [[ "$packed_sections" != *".debug_line "* ]] || { echo "Unstripped library in APK for $abi" >&2; exit 1; }
  generated=( android-app/build/crashlytics/"$variant"/nativeSymbols/*-"$id".sym )
  [[ ${#generated[@]} == 1 && -s "${generated[0]}" ]] || { echo "Missing or ambiguous Crashlytics symbol file for $abi ($id)" >&2; exit 1; }
  echo "$abi $lib $id" | tee -a "$manifest"
}
# AndroidX, JNA and Crashlytics also ship native libraries.
abis=(arm64-v8a armeabi-v7a x86_64)
entries=$(unzip -Z1 "${apks[0]}")
wings=$(grep -E '^lib/[^/]+/lib(wings[^/]*|profile_transfer)\.so$' <<< "$entries" | sort || true)
expected=$(printf 'lib/%s/libwings_core.so\n' "${abis[@]}" | sort)
[[ "$wings" == "$expected" ]] || {
  echo "Expected only libwings_core.so per ABI, found: $wings" >&2
  exit 1
}
for abi in "${abis[@]}"; do
  verify_lib "$abi" libwings_core.so "android-bindings/build/rustJniLibs/android/$abi/libwings_core.so"
  exports=$("${readelf[0]}" --dyn-syms --wide "$work/packed.so")
  for symbol in Java_rs_wings_android_Application_javaInit clash_android_tproxy_main \
      uniffi_wings_core_fn_func_open_transfer uniffi_wings_controller_fn_method_clashcontroller_get_proxies; do
    grep -w "$symbol" <<< "$exports" > /dev/null || { echo "Missing $symbol for $abi" >&2; exit 1; }
  done
done
test -s "android-app/build/outputs/mapping/$variant/mapping.txt"
