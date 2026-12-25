import Shared
import SwiftUI
import UIKit

/// Shows the pages and questions Compose asks for (NativePage.kt) as system sheets and alerts. The pages open at once are
/// one navigation stack: the first is a sheet, the rest are pushed on it. What should show is kept apart from what does,
/// and `sync` moves one step at a time, so nothing is ever presented twice or during another transition.
final class NativePagesPresenter: NSObject, UINavigationControllerDelegate, UIAdaptivePresentationControllerDelegate {
    private unowned let host: UIViewController
    private unowned let bridge: NativeUiBridge
    private var wanted: [NativeShownPage] = []
    private var wantedAlert: NativeShownAlert?
    private var open: [PageController] = []
    private var stack: UINavigationController?
    private var alert: (id: Int32, controller: UIAlertController)?
    /// Closed by the person; Compose hears of it and takes them away a moment later. Ids are never used again.
    private var closed: Set<Int32> = []
    private var moving = false
    private var dark = false
    private var tint: UIColor = .tintColor

    init(host: UIViewController, bridge: NativeUiBridge) {
        self.host = host
        self.bridge = bridge
    }

    func present(pages: [NativeShownPage], alert: NativeShownAlert?) {
        wanted = pages
        wantedAlert = alert
        closed.formIntersection(pages.map(\.id) + (alert.map { [$0.id] } ?? []))
        // After this pass of Compose, so one screen making way for another is one change here.
        DispatchQueue.main.async { [weak self] in self?.sync() }
    }

    func look(dark: Bool, tint: UIColor) {
        self.dark = dark
        self.tint = tint
        stack?.overrideUserInterfaceStyle = dark ? .dark : .light
        stack?.view.tintColor = tint
        open.forEach { $0.state.tint = Color(tint); $0.tintDone() }
    }

    private func sync() {
        guard !moving else { return }
        let pages = wanted.filter { !closed.contains($0.id) }
        for page in pages { open.first { $0.id == page.id }?.show(page.page) }

        let question = wantedAlert.flatMap { closed.contains($0.id) ? nil : $0 }
        if let alert, alert.id != question?.id {
            self.alert = nil
            return move { alert.controller.presentingViewController?.dismiss(animated: true, completion: $0) ?? $0() }
        }
        if pages.map(\.id) != open.map(\.id) {
            if pages.isEmpty {
                let leaving = stack
                stack = nil
                open = []
                return move { done in
                    if let from = leaving?.presentingViewController { from.dismiss(animated: true, completion: done) } else { done() }
                }
            }
            open = pages.map { page in open.first { $0.id == page.id } ?? PageController(page, bridge: bridge, tint: tint) }
            if let stack {
                stack.setViewControllers(open, animated: true)
            } else {
                let stack = makeStack()
                self.stack = stack
                return present(stack, from: host)
            }
        }
        if let question, alert == nil {
            let controller = makeAlert(question)
            alert = (question.id, controller)
            present(controller, from: stack ?? host)
        }
    }

    private func move(_ step: (@escaping () -> Void) -> Void) {
        moving = true
        step { [weak self] in
            self?.moving = false
            self?.sync()
        }
    }

    /// Waits for whatever [from] still presents, such as the menu this was chosen from: UIKit drops a second one.
    private func present(_ controller: UIViewController, from: UIViewController) {
        moving = true
        guard from.presentedViewController == nil else {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) { [weak self] in self?.present(controller, from: from) }
            return
        }
        move { from.present(controller, animated: true, completion: $0) }
    }

    private func makeStack() -> UINavigationController {
        let stack = UINavigationController()
        stack.setViewControllers(open, animated: false)
        stack.delegate = self
        stack.overrideUserInterfaceStyle = dark ? .dark : .light
        stack.view.tintColor = tint
        stack.presentationController?.delegate = self
        if let sheet = stack.sheetPresentationController {
            let brief = open.first?.page.brief == true
            sheet.detents = brief ? [.medium(), .large()] : [.large()]
            sheet.prefersGrabberVisible = brief
            // A phone held sideways: up from the bottom edge, and a brief one no wider than it needs, so the view shows beside it.
            sheet.prefersEdgeAttachedInCompactHeight = true
            sheet.widthFollowsPreferredContentSizeWhenEdgeAttached = brief
            if brief { stack.preferredContentSize = CGSize(width: 400, height: 320) }
        }
        return stack
    }

    private func makeAlert(_ question: NativeShownAlert) -> UIAlertController {
        let words = question.alert
        let controller = UIAlertController(title: words.title, message: words.message, preferredStyle: .alert)
        controller.overrideUserInterfaceStyle = dark ? .dark : .light
        controller.view.tintColor = tint
        let answer = { [weak self] (yes: Bool) in
            guard let self else { return }
            alert = nil
            closed.insert(question.id)
            bridge.answered(id: question.id, yes: yes)
        }
        controller.addAction(UIAlertAction(title: words.cancel, style: .cancel) { _ in answer(false) })
        controller.addAction(UIAlertAction(title: words.confirm, style: words.destructive ? .destructive : .default) { _ in answer(true) })
        return controller
    }

    private func close(_ pages: [PageController]) {
        closed.formUnion(pages.map(\.id))
        for page in pages.reversed() { bridge.pageClosed(id: page.id) }
    }

    /// Swiped down.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        guard presentationController.presentedViewController === stack else { return }
        let pages = open
        stack = nil
        open = []
        close(pages)
    }

    /// Went back, with the button or a swipe.
    func navigationController(_ navigationController: UINavigationController, didShow viewController: UIViewController, animated: Bool) {
        guard navigationController === stack else { return }
        let left = navigationController.viewControllers.count
        guard left < open.count else { return }
        let gone = Array(open[left...])
        open.removeLast(gone.count)
        close(gone)
    }
}

// MARK: - One page

private final class PageState: ObservableObject {
    @Published var page: NativePage
    @Published var tint: Color
    init(page: NativePage, tint: Color) {
        self.page = page
        self.tint = tint
    }
}

private final class PageController: UIHostingController<PageView>, UISearchResultsUpdating {
    let id: Int32
    let state: PageState
    var page: NativePage { state.page }
    private weak var bridge: NativeUiBridge?
    /// What was typed so far: Compose says it back a moment later, which must not undo newer typing.
    private var typed: Set<String> = []
    private var focused = false

    init(_ shown: NativeShownPage, bridge: NativeUiBridge, tint: UIColor) {
        id = shown.id
        state = PageState(page: shown.page, tint: Color(tint))
        self.bridge = bridge
        super.init(rootView: PageView(state: state, id: shown.id, bridge: bridge))
        navigationItem.title = shown.page.title
        navigationItem.largeTitleDisplayMode = .never
        if let search = shown.page.search {
            let field = UISearchController()
            field.searchResultsUpdater = self
            field.obscuresBackgroundDuringPresentation = false
            field.searchBar.placeholder = search.prompt
            field.searchBar.text = search.query
            navigationItem.searchController = field
            navigationItem.hidesSearchBarWhenScrolling = false
            navigationItem.preferredSearchBarPlacement = .stacked
        }
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // The sheet itself closes with Done or Close; a page pushed on it goes back.
        guard navigationController?.viewControllers.first === self else { return }
        navigationItem.rightBarButtonItem = UIBarButtonItem(systemItem: page.done ? .done : .close, primaryAction: UIAction { [weak self] _ in
            guard let self else { return }
            bridge?.pageClosed(id: id)
        })
        tintDone()
    }

    /// Done is a white tick on the accent, which is pale in the dark.
    func tintDone() {
        guard page.done, let tint = navigationController?.view.tintColor else { return }
        navigationItem.rightBarButtonItem?.tintColor = tint.underWhite
    }

    func show(_ page: NativePage) {
        guard page != state.page else { return }
        if navigationItem.title != page.title { navigationItem.title = page.title }
        state.page = page
        // Put in by the app: what a shared link stood for.
        if let query = page.search?.query, !typed.contains(query), let bar = navigationItem.searchController?.searchBar, bar.text != query { bar.text = query }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard page.search?.focus == true, !focused else { return }
        focused = true
        DispatchQueue.main.async { [weak self] in self?.navigationItem.searchController?.searchBar.becomeFirstResponder() }
    }

    func updateSearchResults(for searchController: UISearchController) {
        let query = searchController.searchBar.text ?? ""
        if query != page.search?.query { typed.insert(query); bridge?.searched(id: id, query: query) }
    }
}

private struct PageView: View {
    @ObservedObject var state: PageState
    let id: Int32
    weak var bridge: NativeUiBridge?

    var body: some View {
        Form {
            ForEach(Array(state.page.sections.enumerated()), id: \.offset) { _, section in
                Section {
                    ForEach(section.rows, id: \.id) { row in
                        RowView(row: row, page: id, bridge: bridge, refresh: { state.objectWillChange.send() })
                    }
                } header: {
                    if let title = section.title { Text(title) }
                } footer: {
                    if let footer = section.footer { Text(footer) }
                }
            }
        }
        .scrollDismissesKeyboard(.immediately)
        .tint(state.tint)
    }
}

private struct RowView: View {
    let row: NativeRow
    let page: Int32
    weak var bridge: NativeUiBridge?
    /// Draws the page again from what Compose last said, in case it did not take a change.
    let refresh: () -> Void

    var body: some View {
        switch row.kind {
        case .switch_:
            Toggle(isOn: Binding(get: { row.on }, set: { bridge?.rowSwitched(id: page, row: row.id, on: $0); refresh() })) { Words(row: row) }
                .disabled(!row.enabled)
        case .choice:
            Picker(selection: Binding(get: { Int(row.selected) }, set: { bridge?.rowChose(id: page, row: row.id, index: Int32($0)); refresh() })) {
                ForEach(Array(row.options.enumerated()), id: \.offset) { index, option in Text(option).tag(index) }
            } label: { Words(row: row) }
                .pickerStyle(.menu)
                .tint(.secondary)
                .disabled(!row.enabled)
        case .slider:
            SliderRow(row: row) { bridge?.rowChose(id: page, row: row.id, index: Int32($0)) }
        case .field:
            FieldRow(row: row) { bridge?.rowTyped(id: page, row: row.id, text: $0) }
        case .link:
            Button { bridge?.rowTapped(id: page, row: row.id) } label: {
                HStack {
                    Words(row: row).foregroundStyle(Color.primary)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary).accessibilityHidden(true)
                }
            }
        case .action:
            Button(role: row.destructive ? .destructive : nil) { bridge?.rowTapped(id: page, row: row.id) } label: {
                Text(row.title).fontWeight(row.strong ? .semibold : nil)
            }
            .disabled(!row.enabled)
        case .body:
            Text(row.title).textSelection(.enabled)
        case .progress where row.title.isEmpty:
            ProgressView().frame(maxWidth: .infinity)
        case .progress:
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(row.title)
                    Spacer(minLength: 8)
                    if row.progress == nil { ProgressView() }
                    endButton
                }
                if let done = row.progress { ProgressView(value: Double(truncating: done)) }
            }
        case .item:
            HStack {
                Button { bridge?.rowTapped(id: page, row: row.id) } label: {
                    HStack {
                        Words(row: row).foregroundStyle(Color.primary)
                        Spacer(minLength: 8)
                        if row.on { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(.tint).accessibilityHidden(true) }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(row.on ? .isSelected : [])
                ends
            }
        default:
            HStack {
                if let value = row.value {
                    LabeledContent { Text(value) } label: { Words(row: row) }
                } else {
                    Words(row: row)
                    Spacer(minLength: 8)
                }
                ends
            }
        }
    }

    @ViewBuilder private var ends: some View {
        if row.busy { ProgressView() }
        endButton
        if let label = row.delete_ {
            Button(role: .destructive) { bridge?.rowDelete(id: page, row: row.id) } label: { Image(systemName: "trash").frame(minWidth: 32, minHeight: 32) }
                .buttonStyle(.borderless)
                .disabled(!row.enabled)
                .accessibilityLabel(label)
        }
    }

    @ViewBuilder private var endButton: some View {
        if let title = row.button {
            Button(title) { bridge?.rowButton(id: page, row: row.id) }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .disabled(!row.enabled)
                .accessibilityLabel(row.buttonLabel ?? title)
        }
    }
}

private struct Words: View {
    let row: NativeRow

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(row.title).fontWeight(row.strong ? .semibold : nil)
            if let detail = row.detail { Text(detail).font(.subheadline).foregroundStyle(.secondary) }
        }
    }
}

/// Compose may clean what is typed (letters in a number). The field shows the result once typing pauses, so a late answer
/// never undoes newer typing.
private struct FieldRow: View {
    let row: NativeRow
    let typed: (String) -> Void
    @State private var text = ""
    @State private var accepted = ""
    @State private var pause: Task<Void, Never>?

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            TextField(row.title, text: $text)
                .submitLabel(.done)
                .autocorrectionDisabled()
                .keyboardType(row.numeric ? .numbersAndPunctuation : .default)
            if let problem = row.detail { Text(problem).font(.footnote).foregroundStyle(.red) }
        }
            .onAppear { accepted = row.value ?? ""; text = accepted }
            .onChange(of: text) { _, new in
                guard new != accepted || pause != nil else { return }
                typed(new)
                pause?.cancel()
                pause = Task { @MainActor in
                    try? await Task.sleep(for: .milliseconds(400))
                    guard !Task.isCancelled else { return }
                    pause = nil
                    text = accepted
                }
            }
            .onChange(of: row.value) { _, new in
                accepted = new ?? ""
                if pause == nil { text = accepted }
            }
    }
}

/// Steps with a name each; the choice is made when the thumb is let go.
private struct SliderRow: View {
    let row: NativeRow
    let chose: (Int) -> Void
    @State private var step: Double = 0

    private var name: String { row.options.indices.contains(Int(step)) ? row.options[Int(step)] : "" }

    var body: some View {
        VStack(alignment: .leading) {
            LabeledContent(row.title, value: name).accessibilityHidden(true)
            Slider(value: $step, in: 0...Double(max(row.options.count - 1, 1)), step: 1) { editing in
                if !editing, Int(step) != Int(row.selected) { chose(Int(step)) }
            }
            .accessibilityLabel(row.title)
            .accessibilityValue(name)
        }
        .onAppear { step = Double(row.selected) }
        .onChange(of: row.selected) { _, new in step = Double(new) }
    }
}

private extension UIColor {
    /// As much darker as it takes for white on it to be read (a contrast of 4.5).
    var underWhite: UIColor {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard getRed(&r, green: &g, blue: &b, alpha: &a) else { return self }
        let linear = { (c: CGFloat) in c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4) }
        var k: CGFloat = 1
        while k > 0, 0.2126 * linear(r * k) + 0.7152 * linear(g * k) + 0.0722 * linear(b * k) > 0.183 { k -= 0.05 }
        return UIColor(red: r * k, green: g * k, blue: b * k, alpha: a)
    }
}
