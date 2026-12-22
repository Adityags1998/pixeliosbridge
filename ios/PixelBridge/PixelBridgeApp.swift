import SwiftUI

@main
struct PixelBridgeApp: App {
    @StateObject private var viewModel = BridgeViewModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(viewModel)
                .environmentObject(viewModel.peripheral)
        }
    }
}
