fn main() {
    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap();
    if target_os == "ios" {
        cc::Build::new()
            .cpp(true)
            .file("src/cronet_ios.cc")
            .compile("cronet_ios");
        for framework in [
            "CoreGraphics",
            "CoreTelephony",
            "CoreText",
            "Network",
            "UniformTypeIdentifiers",
        ] {
            println!("cargo::rustc-link-lib=framework={framework}");
        }
        // Cronet imports the res_9_* API exported by this iOS SDK stub.
        println!("cargo::rustc-link-lib=resolv.9");
        println!("cargo::rerun-if-changed=src/cronet_ios.cc");
    } else if target_os == "android" {
        println!("cargo::rustc-link-arg-cdylib=-Wl,--build-id=sha1");
        println!(
            "cargo::rustc-link-arg-cdylib=-Wl,-z,max-page-size=16384,-soname,libclash_android_ffi.so"
        );
        println!("cargo::rustc-link-arg-cdylib=-Wl,--pack-dyn-relocs=android");
        // Android loads this library at startup. Reject unresolved imports at link time.
        println!("cargo::rustc-link-arg-cdylib=-Wl,-z,defs");
        println!("cargo::rustc-link-arg-cdylib=-landroid");
    }
}
