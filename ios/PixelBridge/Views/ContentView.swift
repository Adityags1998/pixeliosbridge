import SwiftUI

struct ContentView: View {
    var body: some View {
        TabView {
            StatusView()
                .tabItem {
                    Label("Bridge", systemImage: "applewatch.radiowaves.left.and.right")
                }

            FitnessView()
                .tabItem { Label("Fitness", systemImage: "figure.walk") }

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
