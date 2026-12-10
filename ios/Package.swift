// swift-tools-version: 5.9
import PackageDescription

let nativeLibraries: [LinkerSetting] = [/* native-static-libs */]

let package = Package(
    name: "WingsController",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "WingsController", targets: ["WingsController"]),
        .library(name: "WingsCore", targets: ["WingsCore"])
    ],
    targets: [
        .binaryTarget(name: "WingsControllerFFI", path: "WingsControllerFFI.xcframework"),
        .target(name: "WingsCore", dependencies: ["WingsControllerFFI"], linkerSettings: nativeLibraries),
        .target(name: "WingsController", dependencies: ["WingsControllerFFI"], linkerSettings: nativeLibraries)
    ]
)
