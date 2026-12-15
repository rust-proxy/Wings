fn main() {
    let target_os = std::env::var("CARGO_CFG_TARGET_OS").unwrap();
    if target_os == "ios" && std::env::var("CARGO_CFG_TARGET_ABI").as_deref() == Ok("sim") {
        cc::Build::new()
            .cpp(true)
            .file("src/cronet_ios.cc")
            .compile("cronet_ios");
        println!("cargo::rerun-if-changed=src/cronet_ios.cc");
    }
}
