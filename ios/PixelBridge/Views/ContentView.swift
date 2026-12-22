import SwiftUI

struct ContentView: View {
    var body: some View {
        TabView {
            StatusView()
                .tabItem {
                    Label("Bridge", systemImage: "applewatch.radiowaves.left.and.right")
                }

            SetupGuideView()
                .tabItem {
                    Label("Setup", systemImage: "checklist")
                }

            SettingsView()
                .tabItem {
                    Label("Settings", systemImage: "gearshape")
                }
        }
    }
}
