fn main() {
    if std::env::var("CARGO_CFG_TARGET_OS").unwrap() == "android" {
        println!("cargo::rustc-link-arg-cdylib=-Wl,--build-id=sha1");
        println!(
            "cargo::rustc-link-arg-cdylib=-Wl,-z,max-page-size=16384,-soname,libwings_core.so"
        );
        println!("cargo::rustc-link-arg-cdylib=-Wl,--pack-dyn-relocs=android");
        // Android loads this library at startup. Reject unresolved imports at link time.
        println!("cargo::rustc-link-arg-cdylib=-Wl,-z,defs");
        println!("cargo::rustc-link-arg-cdylib=-landroid");
    }
}
