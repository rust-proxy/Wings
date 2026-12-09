// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "WingsController",
    platforms: [.iOS(.v15)],
    products: [.library(name: "WingsController", targets: ["WingsController"])],
    targets: [
        .binaryTarget(name: "WingsControllerFFI", path: "WingsControllerFFI.xcframework"),
        .target(name: "WingsController", dependencies: ["WingsControllerFFI"])
    ]
)
