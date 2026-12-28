import AppKit

/// The controls travel with a pane when the page pair switches between side by side and compact.
final class ComparisonPaneBar: NSVisualEffectView {
    struct Action {
        var title: String
        var icon: String
        var showsTitle = false
        var run: () -> Void
    }

    static let height: CGFloat = 32
    private let titleLabel = NSTextField(labelWithString: "")
    private let row = NSStackView()
    private var actions: [Action] = []

    init() {
        super.init(frame: .zero)
        material = .windowBackground
        blendingMode = .withinWindow
        titleLabel.font = .systemFont(ofSize: NSFont.smallSystemFontSize, weight: .semibold)
        titleLabel.lineBreakMode = .byTruncatingTail
        titleLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        row.orientation = .horizontal
        row.spacing = 7
        row.addArrangedSubview(titleLabel)
        addSubview(row)
        row.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            row.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 9),
            row.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -9),
            row.centerYAnchor.constraint(equalTo: centerYAnchor),
        ])
    }

    required init?(coder: NSCoder) { fatalError() }

    func configure(title: String, actions: [Action]) {
        let labelsChanged = self.actions.map(\.title) != actions.map(\.title)
        self.actions = actions
        titleLabel.stringValue = title
        guard labelsChanged else { return }
        for view in row.arrangedSubviews.dropFirst() {
            row.removeArrangedSubview(view)
            view.removeFromSuperview()
        }
        for (index, action) in actions.enumerated() {
            let image = NSImage(systemSymbolName: action.icon, accessibilityDescription: action.title) ?? NSImage()
            let button = action.showsTitle
                ? NSButton(title: action.title, image: image, target: self, action: #selector(run(_:)))
                : NSButton(image: image, target: self, action: #selector(run(_:)))
            button.bezelStyle = .texturedRounded
            button.tag = index
            button.toolTip = action.title
            button.setAccessibilityLabel(action.title)
            row.addArrangedSubview(button)
        }
    }

    @objc private func run(_ sender: NSButton) {
        guard actions.indices.contains(sender.tag) else { return }
        actions[sender.tag].run()
    }
}
