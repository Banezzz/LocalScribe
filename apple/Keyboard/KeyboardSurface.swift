import UIKit

@MainActor
private final class LetterKey: UIButton {
    var accessiblePress: (() -> Void)?
    override func accessibilityActivate() -> Bool {
        guard isEnabled, let accessiblePress else { return false }
        accessiblePress()
        return true
    }
}

@MainActor
final class TypingBoard: UIView {
    typealias Action = TypingLayout.Action
    private var grid: [[TypingLayout.Key]] = []
    private var buttons: [[UIButton]] = []
    private var held: [ObjectIdentifier: (Action, String)] = [:]
    private var layout: TypingLayout?
    var onAction: ((Action) -> Void)?
    var stopDeleting: (() -> Void)?
    var moveCaret: ((Int) -> Void)?
    private lazy var scrub = UIPanGestureRecognizer(target: self, action: #selector(scrubSpace(_:)))

    @objc private func scrubSpace(_ pan: UIPanGestureRecognizer) {
        guard pan.state == .began || pan.state == .changed, layout?.composing == false,
              let button = pan.view as? UIButton, action(button) == .space else { return }
        cancel(button)
        let offset = Int(pan.translation(in: self).x / 11)
        guard offset != 0 else { return }
        pan.setTranslation(.zero, in: self)
        moveCaret?(offset)
    }

    func cancelScrubbing() {
        scrub.isEnabled = false
        scrub.isEnabled = layout?.composing == false
    }

    func cancelTouches() {
        held.removeAll()
        stopDeleting?()
    }

    private func makeKey() -> UIButton {
        let button = LetterKey(frame: .zero)
        button.layer.cornerRadius = 6
        button.layer.cornerCurve = .continuous
        button.layer.shadowOffset = CGSize(width: 0, height: 1)
        button.layer.shadowOpacity = 0.18
        button.layer.shadowRadius = 0
        button.titleLabel?.adjustsFontSizeToFitWidth = true
        button.titleLabel?.minimumScaleFactor = 0.5
        button.titleLabel?.lineBreakMode = .byClipping
        button.addTarget(self, action: #selector(start(_:)), for: .touchDown)
        button.addTarget(self, action: #selector(finish(_:)), for: .touchUpInside)
        button.addTarget(self, action: #selector(cancel(_:)), for: [.touchCancel, .touchUpOutside, .touchDragExit])
        button.accessiblePress = { [weak self, weak button] in
            guard let self, let button, let stroke = self.action(button) else { return }
            self.onAction?(stroke)
            self.stopDeleting?()
        }
        addSubview(button)
        return button
    }

    func display(_ state: TypingLayout) {
        guard layout != state else { return }
        layout = state
        grid = state.rows()
        scrub.isEnabled = !state.composing
        if buttons.map({ $0.count }) != grid.map({ $0.count }) {
            cancelTouches()
            buttons.flatMap { $0 }.forEach { $0.removeFromSuperview() }
            buttons = grid.map { row in row.map { _ in makeKey() } }
        }
        for r in grid.indices {
            for c in grid[r].indices {
                let key = grid[r][c]
                let button = buttons[r][c]
                button.tag = r * 100 + c
                button.accessibilityLabel = key.label
                button.accessibilityHint = nil
                if key.action == .space {
                    if scrub.view !== button { button.addGestureRecognizer(scrub) }
                    if !state.composing { button.accessibilityHint = "左右滑动移动光标" }
                }
                button.setTitle(key.title, for: .normal)
                let selected: Bool
                let normal: Bool
                switch key.action {
                case .shift: selected = state.shift != .lower; normal = false
                case .page(let page): selected = page == state.page; normal = false
                case .letter, .write, .space: selected = false; normal = true
                default: selected = false; normal = false
                }
                let font: CGFloat = key.title.count == 1 ? 22 : (state.keypad && normal ? 17 : 15)
                button.titleLabel?.font = .systemFont(ofSize: font, weight: selected ? .semibold : .regular)
                button.setTitleColor(selected ? .white : .label, for: .normal)
                button.backgroundColor = selected ? .systemTeal : (normal ? .secondarySystemGroupedBackground : .systemGray4)
                button.alpha = 1
            }
        }
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard !grid.isEmpty else { return }
        let h = bounds.height / CGFloat(grid.count)
        for r in grid.indices {
            let row = grid[r]
            let inset: CGFloat = r == 1 && row.count == 9 ? bounds.width * 0.05 : 0
            let unit = (bounds.width - 2 * inset) / CGFloat(row.reduce(0.0) { $0 + $1.weight })
            var x = inset
            for c in row.indices {
                let width = CGFloat(row[c].weight) * unit
                let button = buttons[r][c]
                button.frame = CGRect(x: x, y: CGFloat(r) * h, width: width, height: h)
                    .insetBy(dx: bounds.width < 360 ? 1.5 : 2.5, dy: h < 42 ? 2 : 3).integral
                button.layer.shadowPath = UIBezierPath(roundedRect: button.bounds, cornerRadius: 6).cgPath
                x += width
            }
        }
    }

    private func action(_ button: UIButton) -> Action? {
        let r = button.tag / 100, c = button.tag % 100
        guard buttons.indices.contains(r), buttons[r].indices.contains(c), buttons[r][c] === button else { return nil }
        return grid[r][c].action
    }

    @objc private func start(_ button: UIButton) {
        guard let stroke = action(button) else { return }
        held[ObjectIdentifier(button)] = (stroke, button.currentTitle ?? "")
        button.alpha = 0.56
        if stroke == .backspace { onAction?(stroke) }
    }

    @objc private func cancel(_ button: UIButton) {
        if held.removeValue(forKey: ObjectIdentifier(button))?.0 == .backspace { stopDeleting?() }
        button.alpha = 1
    }

    @objc private func finish(_ button: UIButton) {
        let touch = held[ObjectIdentifier(button)]
        cancel(button)
        guard let (stroke, title) = touch, stroke != .backspace, stroke == action(button),
              button.currentTitle == title else { return }
        onAction?(stroke)
    }


}

// One row in the toolbar, a wrapping list when expanded. Each button captures
// the query generation that produced it; no recycled titles are reparsed.
@MainActor
final class CandidateFlow: UIScrollView {
    private var buttons: [UIButton] = []
    private var widths: [CGFloat] = []
    private let wrap: Bool

    init(wrap: Bool) {
        self.wrap = wrap
        super.init(frame: .zero)
        showsVerticalScrollIndicator = wrap
        showsHorizontalScrollIndicator = false
        isDirectionalLockEnabled = true
        delaysContentTouches = false
        contentInsetAdjustmentBehavior = .never
    }

    required init?(coder: NSCoder) { fatalError() }

    func display(_ values: [KeyboardComposition.Choice], reading: Bool, choose: @escaping (Int) -> Void) {
        buttons.forEach { $0.removeFromSuperview() }
        buttons.removeAll()
        widths.removeAll()
        contentOffset = .zero
        for (index, item) in values.enumerated() {
            let button = UIButton(type: .system)
            let subtitle = reading && !item.reading.isEmpty ? item.reading : ""
            button.accessibilityLabel = item.text + " " + subtitle
            button.tintColor = index == 0 ? .systemTeal : .label
            button.titleLabel?.textAlignment = .center
            button.titleLabel?.numberOfLines = wrap ? 0 : (subtitle.isEmpty ? 1 : 2)
            button.titleLabel?.font = .systemFont(ofSize: subtitle.isEmpty ? 17 : 14, weight: index == 0 ? .semibold : .regular)
            button.titleLabel?.lineBreakMode = wrap ? .byCharWrapping : .byTruncatingTail
            button.setTitle(item.text + (subtitle.isEmpty ? "" : "\n" + subtitle), for: .normal)
            button.addAction(UIAction { _ in choose(index) }, for: .touchUpInside)
            let width = max(43, button.sizeThatFits(CGSize(width: 2048, height: 80)).width + 18)
            buttons.append(button)
            widths.append(width)
            addSubview(button)
        }
        setNeedsLayout()
    }

    override func touchesShouldCancel(in view: UIView) -> Bool { true }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0 else { return }
        var x: CGFloat = 0, y: CGFloat = 0, line: CGFloat = 0
        for i in buttons.indices {
            let width = wrap ? min(bounds.width, widths[i]) : widths[i]
            if wrap && x + width > bounds.width {
                x = 0
                y += line
                line = 0
            }
            let height = wrap ? max(44, buttons[i].sizeThatFits(CGSize(width: width, height: 400)).height + 8) : bounds.height
            buttons[i].frame = CGRect(x: x, y: y, width: width, height: height)
            line = max(line, height)
            x += width
        }
        let size = CGSize(width: wrap ? bounds.width : x, height: wrap ? y + line : bounds.height)
        if contentSize != size { contentSize = size }
    }
}
