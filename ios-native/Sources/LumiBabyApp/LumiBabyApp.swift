import SwiftUI

@main
struct LumiBabyApp: App {
    var body: some Scene {
        WindowGroup {
            LumiRootView()
                .preferredColorScheme(.dark)
        }
    }
}
