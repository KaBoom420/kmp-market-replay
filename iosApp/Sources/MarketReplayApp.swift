import MarketReplayKit
import SwiftUI

struct ReplayWindow: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.mainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}

@main
struct MarketReplayApp: App {
    var body: some Scene {
        WindowGroup {
            ReplayWindow()
                .ignoresSafeArea()
                .preferredColorScheme(.dark)
        }
    }
}
