import SwiftUI
import Shared

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    init() {
        if let firebase = FirebaseTelemetry.create() { Telemetry.shared.backend = firebase }
    }

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                // peakbud: links (Info.plist), e.g. from a Shortcut: a place to open in "Choose a spot".
                .onOpenURL { IncomingLinks.shared.offer(text: $0.absoluteString) }
        }
    }
}

/// Hosts the shared Compose Multiplatform UI (shared/src/iosMain/.../MainViewController.kt) under the system tab bar
/// (TabBarHostController below).
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        TabBarHostController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// Lets the shared code hold the Simple UI in landscape (OrientationLock in Composables.ios.kt); otherwise the
/// orientations from Info.plist apply, as before.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        OrientationLock.shared.landscape ? .landscape : .allButUpsideDown
    }

    /// iOS woke the app because downloads it handed over (SystemTransfers.ios.kt) ended while it was suspended or closed.
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String,
                     completionHandler: @escaping () -> Void) {
        SystemTransfers_iosKt.handleBackgroundTransferEvents(identifier: identifier, done: completionHandler)
    }
}

// MARK: - System tab bar

/// Hosts the one shared Compose view controller full screen, with a system `UITabBar` floating over its bottom edge
/// (Liquid Glass on iOS 26, the standard bar before). The Compose screens choose the tabs, the selection and whether
/// the bar shows (NativeTabBar.kt); this controller draws them and reports taps and the bar's height back.
final class TabBarHostController: UIViewController, UITabBarDelegate, NativeTabBarHost, NativeUiHost {
    private let bridge = NativeTabBarBridge()
    private let ui = NativeUiBridge()
    private let controls = NativeControlsView()
    private lazy var pages = NativePagesPresenter(host: self, bridge: ui)
    private let tabBar = UITabBar()
    private var symbols: [(String, String)] = []
    private var shown = false
    private var styledDark: Bool?
    private var tint: (light: UIColor, dark: UIColor)?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        let compose = MainViewControllerKt.MainViewController(tabBar: bridge, native: ui)
        addChild(compose)
        compose.view.frame = view.bounds
        compose.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(compose.view)
        compose.didMove(toParent: self)

        controls.frame = view.bounds
        controls.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        controls.onAction = { [weak self] id, action in self?.ui.controlTapped(id: id, action: action) }
        view.addSubview(controls)

        tabBar.delegate = self
        tabBar.translatesAutoresizingMaskIntoConstraints = false
        tabBar.isHidden = true
        tabBar.alpha = 0
        view.addSubview(tabBar)
        NSLayoutConstraint.activate([
            tabBar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            tabBar.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            tabBar.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
        ])
        bridge.host = self
        ui.host = self
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // Measured whether or not the bar shows, so content keeps the same insets when it hides (no jump).
        // From center and bounds, not frame: while hidden the bar is moved down by a transform, which frame includes.
        bridge.heightChanged(points: Double(view.bounds.maxY - (tabBar.center.y - tabBar.bounds.height / 2)))
    }

    // MARK: NativeTabBarHost

    func render(tabs: [NativeTab], selected: Int32, visible: Bool, accent: Int32, darkAccent: Int32, dark: Bool) {
        // The glass keeps its first look when only the style changes, so new items are made then too.
        let restyled = dark != styledDark
        if restyled {
            styledDark = dark
            tabBar.traitOverrides.userInterfaceStyle = dark ? .dark : .light
        }
        let wanted = tabs.map { ($0.title, $0.symbol) }
        if restyled || !wanted.elementsEqual(symbols, by: { $0 == $1 }) {
            symbols = wanted
            tabBar.setItems(tabs.enumerated().map { index, tab in
                let item = UITabBarItem(title: tab.title, image: UIImage(systemName: tab.symbol), tag: index)
                item.selectedImage = UIImage(systemName: tab.symbol + ".fill")
                item.accessibilityIdentifier = "tab_\(index)"
                return item
            }, animated: false)
        }
        for (index, item) in (tabBar.items ?? []).enumerated() where index < tabs.count {
            item.isEnabled = tabs[index].enabled
        }
        let items = tabBar.items ?? []
        tabBar.selectedItem = items.indices.contains(Int(selected)) ? items[Int(selected)] : nil
        // Liquid Glass also goes dark or light on its own with what is under it (dark ridges in light theme), so the colour
        // follows the look the bar really has.
        let (light, darker) = (UIColor(argb: UInt32(bitPattern: accent)), UIColor(argb: UInt32(bitPattern: darkAccent)))
        if tint?.light != light || tint?.dark != darker {
            tint = (light, darker)
            tabBar.tintColor = UIColor { $0.userInterfaceStyle == .dark ? darker : light }
        }
        setShown(visible)
    }

    private func setShown(_ visible: Bool) {
        guard visible != shown else { return }
        shown = visible
        tabBar.isUserInteractionEnabled = visible
        if visible { tabBar.isHidden = false }
        let offset = CGAffineTransform(translationX: 0, y: tabBar.bounds.height / 2)
        if visible && tabBar.alpha == 0 { tabBar.transform = offset }
        UIView.animate(withDuration: 0.25, delay: 0, options: [.beginFromCurrentState, .curveEaseInOut]) {
            self.tabBar.alpha = visible ? 1 : 0
            self.tabBar.transform = visible ? .identity : offset
        } completion: { _ in
            if !self.shown { self.tabBar.isHidden = true }
        }
    }

    // MARK: NativeUiHost

    func button(id: Int32, button: NativeButton, x: Double, y: Double, width: Double, height: Double) {
        controls.button(id, button, frame: CGRect(x: x, y: y, width: width, height: height))
    }

    func notice(id: Int32, notice: NativeNotice, x: Double, y: Double, width: Double, height: Double) {
        controls.notice(id, notice, frame: CGRect(x: x, y: y, width: width, height: height))
    }

    func remove(id: Int32) { controls.remove(id) }

    func noticeHeight(notice: NativeNotice, width: Double) -> Double { controls.height(of: notice, width: width) }

    func cover(hidden: Bool, covered: Bool) {
        controls.hide(hidden)
        tabBar.accessibilityElementsHidden = covered
    }

    func present(pages: [NativeShownPage], alert: NativeShownAlert?) { self.pages.present(pages: pages, alert: alert) }

    func look(dark: Bool, controlsDark: Bool, accent: Int32) {
        let tint = UIColor(argb: UInt32(bitPattern: accent))
        controls.overrideUserInterfaceStyle = controlsDark ? .dark : .light
        controls.tintColor = tint
        pages.look(dark: dark, tint: tint)
    }

    // MARK: UITabBarDelegate

    func tabBar(_ tabBar: UITabBar, didSelect item: UITabBarItem) {
        bridge.tabTapped(index: Int32(item.tag))
        // UIKit finishes selecting after this returns, so an item that only opens something (Photo) is put back then.
        DispatchQueue.main.async { [weak self] in self?.bridge.restoreSelection() }
    }
}

private extension UIColor {
    convenience init(argb: UInt32) {
        self.init(red: CGFloat((argb >> 16) & 0xFF) / 255, green: CGFloat((argb >> 8) & 0xFF) / 255,
                  blue: CGFloat(argb & 0xFF) / 255, alpha: CGFloat((argb >> 24) & 0xFF) / 255)
    }
}
