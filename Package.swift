// swift-tools-version: 6.2

import PackageDescription

let package = Package(
    name: "VentusWeatherKit",
    platforms: [
        .iOS(.v26),
        .macOS(.v26),
        .tvOS(.v26),
        .visionOS(.v26),
        .watchOS(.v26)
    ],
    products: [
        .library(name: "VentusWeatherKit", targets: ["VentusWeatherKit"]),
    ],
    dependencies: [
        .package(url: "https://github.com/forescoop/ventus-core.git", branch: "dev"),
    ],
    targets: [
        .target(
            name: "VentusWeatherKit",
            dependencies: [.product(name: "Ventus", package: "ventus-core")],
            path: "Sources/VentusWeatherKit"),
        .testTarget(
            name: "VentusWeatherKitTests",
            dependencies: ["VentusWeatherKit", .product(name: "Ventus", package: "ventus-core")],
            path: "Tests/VentusWeatherKitTests"),
    ]
)
