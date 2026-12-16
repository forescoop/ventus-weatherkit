import SwiftUI

public struct WeatherKitAttributionView: View {
    @Environment(\.colorScheme) private var colorScheme
    @State private var attribution: WeatherKitAttribution?
    private let loader: WeatherKitAttributionLoader

    public init(loader: WeatherKitAttributionLoader = .shared) {
        self.loader = loader
    }

    public var body: some View {
        link
            .task { attribution = try? await loader.attribution() }
    }

    @ViewBuilder
    private var link: some View {
#if os(tvOS)
        mark
#else
        Link(destination: attribution?.legalPageURL ?? WeatherKitForecastService.legalPageURL) { mark }
            .buttonStyle(.plain)
#endif
    }

    private var mark: some View {
        Group {
            if let url = attribution?.markURL(dark: colorScheme == .dark) {
                AsyncImage(url: url) { phase in
                    if let image = phase.image {
                        image.resizable().scaledToFit()
                    } else {
                        fallback
                    }
                }
            } else {
                fallback
            }
        }
        .frame(minWidth: 70, maxHeight: 22)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: "Apple Weather"))
        .accessibilityAddTraits(.isLink)
    }

    private var fallback: some View {
        Text(verbatim: "\u{F8FF}Weather")
            .font(.footnote.weight(.semibold))
            .lineLimit(1)
    }
}
