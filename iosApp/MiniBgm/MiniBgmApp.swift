import SwiftUI
import MiniBgmShared

@main
struct MiniBgmApp: App {
    init() {
        let proxyURL = (Bundle.main.object(forInfoDictionaryKey: "BgmOAuthProxyURL") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        MiniBgmIosBridge.shared.start(userAgent: "MiniBgm-iOS/0.1.0", oauthProxyUrl: proxyURL)
    }

    var body: some Scene {
        WindowGroup {
            TabView {
                ScheduleView()
                    .tabItem {
                        Label("排期", systemImage: "calendar")
                    }
                CollectionsView()
                    .tabItem {
                        Label("收藏", systemImage: "bookmark.fill")
                    }
                SearchView()
                    .tabItem {
                        Label("搜索", systemImage: "magnifyingglass")
                    }
            }
        }
    }
}
