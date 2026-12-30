// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "LumiBaby",
    platforms: [.iOS(.v17)],
    products: [.library(name: "LumiBabyCore", targets: ["LumiBabyCore"])],
    dependencies: [
        .package(url: "https://github.com/stasel/WebRTC.git", .upToNextMajor(from: "159.0.0"))
    ],
    targets: [
        .target(name: "LumiBabyCore"),
        .testTarget(name: "LumiBabyCoreTests", dependencies: ["LumiBabyCore"])
    ]
)
