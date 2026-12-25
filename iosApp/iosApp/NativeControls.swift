import Shared
import UIKit

/// The buttons and notices that float over the mountains (NativeUi.kt): Liquid Glass on iOS 26, blurred material
/// before. Compose decides where they go and what they do. Touches that miss them reach the view below.
final class NativeControlsView: UIView {
    var onAction: (Int32, Int32) -> Void = { _, _ in }
    private let glass: UIVisualEffectView
    private var controls: [Int32: UIView] = [:]
    private let ruler = NoticeView()

    override init(frame: CGRect) {
        // One container for all of them, so the glass is drawn together. No spacing: neighbours keep their own shape.
        if #available(iOS 26, *) {
            glass = UIVisualEffectView(effect: UIGlassContainerEffect())
        } else {
            glass = UIVisualEffectView(effect: nil)
        }
        super.init(frame: frame)
        glass.frame = bounds
        glass.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(glass)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard let hit = super.hitTest(point, with: event) else { return nil }
        return controls.values.contains { hit.isDescendant(of: $0) } ? hit : nil
    }

    func button(_ id: Int32, _ button: NativeButton, frame: CGRect) {
        let view: GlassButton = shown(id) { [weak self] in GlassButton { self?.onAction(id, 0) } }
        view.show(button)
        view.frame = frame
    }

    func notice(_ id: Int32, _ notice: NativeNotice, frame: CGRect) {
        let isNew = controls[id] == nil
        let view: NoticeView = shown(id) { [weak self] in
            let view = NoticeView()
            view.onAction = { self?.onAction(id, $0) }
            return view
        }
        let changed = view.show(notice)
        view.frame = frame
        if isNew || changed { UIAccessibility.post(notification: .announcement, argument: [notice.text, notice.detail].compactMap { $0 }.joined(separator: ". ")) }
    }

    func remove(_ id: Int32) {
        guard let view = controls.removeValue(forKey: id) else { return }
        view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        UIView.animate(withDuration: 0.2) { view.alpha = 0 } completion: { _ in view.removeFromSuperview() }
    }

    func height(of notice: NativeNotice, width: CGFloat) -> CGFloat {
        ruler.overrideUserInterfaceStyle = overrideUserInterfaceStyle
        if ruler.superview == nil {
            // In the window, so it has the text size the notices will have.
            ruler.isHidden = true
            addSubview(ruler)
        }
        ruler.show(notice)
        return ruler.height(width: width)
    }

    func hide(_ hidden: Bool) {
        isUserInteractionEnabled = !hidden
        accessibilityElementsHidden = hidden
        UIView.animate(withDuration: 0.2, delay: 0, options: .beginFromCurrentState) { self.alpha = hidden ? 0 : 1 }
    }

    private func shown<V: UIView>(_ id: Int32, make: () -> V) -> V {
        if let view = controls[id] as? V { return view }
        controls[id]?.removeFromSuperview()
        let view = make()
        controls[id] = view
        glass.contentView.addSubview(view)
        view.alpha = 0
        UIView.animate(withDuration: 0.2) { view.alpha = 1 }
        return view
    }
}

/// A round system button with a symbol.
private final class GlassButton: UIButton {
    private var showing: NativeButton?

    init(onTap: @escaping () -> Void) {
        super.init(frame: .zero)
        var style: UIButton.Configuration
        if #available(iOS 26, *) {
            style = .glass()
        } else {
            style = .plain()
            style.background.visualEffect = UIBlurEffect(style: .systemMaterial)
        }
        style.cornerStyle = .capsule
        style.contentInsets = .zero
        style.baseForegroundColor = .label
        style.preferredSymbolConfigurationForImage = UIImage.SymbolConfiguration(pointSize: 18, weight: .medium)
        configuration = style
        addAction(UIAction { _ in onTap() }, for: .primaryActionTriggered)
        // The button keeps its size at larger text sizes; pressing and holding shows it large, as on a tab bar.
        showsLargeContentViewer = true
        addInteraction(UILargeContentViewerInteraction())
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func show(_ button: NativeButton) {
        guard button != showing else { return }
        showing = button
        configuration?.image = UIImage(systemName: button.symbol)
        accessibilityLabel = button.label
        largeContentTitle = button.label
        largeContentImage = UIImage(systemName: button.symbol)
    }
}

/// A message with up to two actions and a close button on one piece of glass.
private final class NoticeView: UIVisualEffectView {
    var onAction: (Int32) -> Void = { _ in }
    private var showing: NativeNotice?
    private let text = UILabel()
    private let detail = UILabel()
    private let main = UIButton(configuration: .plain())
    private let second = UIButton(configuration: .plain())
    private let close = UIButton(configuration: .plain())
    private let actions = UIStackView()
    private let row = UIStackView()

    init() {
        if #available(iOS 26, *) {
            super.init(effect: UIGlassEffect(style: .regular))
            cornerConfiguration = .corners(radius: 24)
        } else {
            super.init(effect: UIBlurEffect(style: .systemMaterial))
            layer.cornerRadius = 24
            layer.cornerCurve = .continuous
            clipsToBounds = true
        }
        for (label, style) in [(text, UIFont.TextStyle.subheadline), (detail, .footnote)] {
            label.font = .preferredFont(forTextStyle: style)
            label.adjustsFontForContentSizeCategory = true
            label.numberOfLines = 0
        }
        text.textColor = .label
        detail.textColor = .secondaryLabel
        let words = UIStackView(arrangedSubviews: [text, detail])
        words.axis = .vertical
        words.spacing = 2
        for (index, button) in [(NativeNotice.companion.ACTION, main), (NativeNotice.companion.SECOND, second), (NativeNotice.companion.CLOSE, close)] {
            button.addAction(UIAction { [weak self] _ in self?.onAction(index) }, for: .primaryActionTriggered)
            button.setContentHuggingPriority(.required, for: .horizontal)
            button.setContentCompressionResistancePriority(.required, for: .horizontal)
            button.heightAnchor.constraint(greaterThanOrEqualToConstant: 44).isActive = true
            button.widthAnchor.constraint(greaterThanOrEqualToConstant: 44).isActive = true
        }
        close.configuration?.image = UIImage(systemName: "xmark")
        close.configuration?.baseForegroundColor = .secondaryLabel
        close.configuration?.preferredSymbolConfigurationForImage = UIImage.SymbolConfiguration(textStyle: .footnote, scale: .default)
        [second, main, close].forEach(actions.addArrangedSubview)
        row.addArrangedSubview(words)
        row.addArrangedSubview(actions)
        row.spacing = 8
        row.isLayoutMarginsRelativeArrangement = true
        row.directionalLayoutMargins = .init(top: 6, leading: 18, bottom: 6, trailing: 8)
        row.frame = contentView.bounds
        row.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        contentView.addSubview(row)
        arrange()
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self]) { (view: NoticeView, _) in view.arrange() }
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    /// Returns whether the words changed.
    @discardableResult func show(_ notice: NativeNotice) -> Bool {
        guard notice != showing else { return false }
        let changed = notice.text != showing?.text
        showing = notice
        text.text = notice.text
        detail.text = notice.detail
        detail.isHidden = notice.detail == nil
        for (button, title) in [(main, notice.action), (second, notice.secondAction)] {
            button.configuration?.title = title
            button.isHidden = title == nil
        }
        close.isHidden = notice.closeLabel == nil
        close.accessibilityLabel = notice.closeLabel
        actions.isHidden = main.isHidden && second.isHidden && close.isHidden
        return changed
    }

    func height(width: CGFloat) -> CGFloat {
        ceil(row.systemLayoutSizeFitting(CGSize(width: width, height: 0), withHorizontalFittingPriority: .required, verticalFittingPriority: .fittingSizeLevel).height)
    }

    /// Larger text needs the whole width: the actions go below it.
    private func arrange() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        row.axis = stacked ? .vertical : .horizontal
        row.alignment = stacked ? .leading : .center
    }
}
