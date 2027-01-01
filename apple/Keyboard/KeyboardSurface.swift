import UIKit

@MainActor
private final class LetterKey: UIButton {
    // Keep the original touch even as it leaves this key. A glide never also
    // fires UIButton's tap action. VoiceOver still activates ordinary keys.
    var trace: ((UITouch, UIEvent?) -> Void)?
    private var tracing = false

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let trace, let touch = touches.first else { super.touchesBegan(touches, with: event); return }
        tracing = true
        trace(touch, event)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard tracing else { super.touchesMoved(touches, with: event); return }
        if let touch = touches.first { trace?(touch, event) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard tracing else { super.touchesEnded(touches, with: event); return }
        tracing = false
        if let touch = touches.first { trace?(touch, event) }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard tracing else { super.touchesCancelled(touches, with: event); return }
        tracing = false
        if let touch = touches.first { trace?(touch, event) }
    }

    // Visible gaps between keys belong to their nearest key, including when
    // the fingers are wider than the keycaps on narrow screens.
    var touchCell = CGRect.zero
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        touchCell.contains(point)
    }

    func style(_ key: TypingLayout.Key, state: TypingLayout) {
        let symbol: String?
        let fill: UIColor
        let text: UIColor
        var size: CGFloat = 15
        var weight: UIFont.Weight = .medium
        switch key.action {
        case .backspace: symbol = "delete.left"
        case .undoStroke: symbol = "arrow.uturn.backward"
        case .shift:
            symbol = state.shift == .locked ? "capslock.fill" : (state.shift == .once ? "shift.fill" : "shift")
        case .enter where key.title == "换行": symbol = "return"
        default: symbol = nil
        }
        switch key.action {
        case .enter:
            fill = MobilePalette.action
            text = .white
            weight = .semibold
        case .space:
            fill = MobilePalette.key
            text = state.composing ? MobilePalette.accent : MobilePalette.muted
        case .letter, .write:
            fill = MobilePalette.key
            text = MobilePalette.ink
            if state.keypad && state.page == .letters && key.title.count > 1 {
                size = 16
            } else if key.title.count == 1 {
                size = 23
                weight = .regular
            }
        case .page(let page) where page == state.page:
            fill = MobilePalette.selection
            text = MobilePalette.accent
        case .shift where state.shift != .lower:
            fill = MobilePalette.key
            text = MobilePalette.accent
        default:
            fill = MobilePalette.tool
            text = MobilePalette.ink
        }
        let icon = symbol.flatMap { UIImage(systemName: $0, withConfiguration:
            UIImage.SymbolConfiguration(pointSize: 17, weight: .medium)) }
        setImage(icon, for: .normal)
        setTitle(icon == nil ? key.title : nil, for: .normal)
        titleLabel?.font = .systemFont(ofSize: size, weight: weight)
        backgroundColor = fill
        tintColor = text
        setTitleColor(text, for: .normal)
        alpha = 1
    }

    var accessiblePress: (() -> Void)?
    override func accessibilityActivate() -> Bool {
        guard isEnabled, let accessiblePress else { return false }
        accessiblePress()
        return true
    }
}

@MainActor
final class TypingBoard: UIView, UIGestureRecognizerDelegate {
    typealias Action = TypingLayout.Action
    private var grid: [[TypingLayout.Key]] = []
    private var buttons: [[LetterKey]] = []
    private var traces: [ObjectIdentifier: GlideTrace] = [:]
    private let trail = CAShapeLayer()
    private var trailPoints: [CGPoint] = []
    private lazy var pad: WritingPad = {
        let pad = WritingPad(frame: .zero)
        pad.isExclusiveTouch = true
        pad.backgroundColor = MobilePalette.key
        pad.layer.cornerRadius = 8
        pad.clipsToBounds = true
        pad.onAction = { [weak self] in self?.onAction?($0) }
        addSubview(pad)
        return pad
    }()
    private var held: [ObjectIdentifier: (Action, String)] = [:]
    private var layout: TypingLayout?
    var onAction: ((Action) -> Void)?
    var stopDeleting: (() -> Void)?
    var moveCaret: ((Int) -> Void)?
    var armSpaceDictation: (() -> Bool)?

    // The hold is recognized on the keyboard root. Once the voice panel
    // covers the keys, release/cancellation still belongs to that root.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard let button = touch.view as? UIButton, action(button) == .space,
              layout?.composing == false else { return false }
        return armSpaceDictation?() == true
    }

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

    var tracing: Bool { !traces.isEmpty || pad.tracing }

    func cancelTouches() {
        held.removeAll()
        traces.removeAll()
        clearTrail()
        pad.cancel()
        buttons.joined().forEach { $0.alpha = 1 }
        stopDeleting?()
    }

    private func makeKey() -> LetterKey {
        let button = LetterKey(frame: .zero)
        button.layer.cornerRadius = 8
        button.layer.cornerCurve = .continuous
        button.layer.shadowOffset = CGSize(width: 0, height: 1)
        button.layer.shadowOpacity = 0.14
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

    func display(_ state: TypingLayout, ink: Handwriting) {
        pad.isHidden = !state.handwriting
        pad.display(ink.strokes)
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
                button.trace = nil
                if state.gliding, case .letter = key.action {
                    button.accessibilityHint = "轻点输入字母，连续滑动拼词"
                    button.trace = { [weak self, weak button] touch, event in
                        guard let self, let button else { return }
                        self.track(touch, event: event, from: button)
                    }
                }
                if key.action == .space {
                    if scrub.view !== button { button.addGestureRecognizer(scrub) }
                    if !state.composing { button.accessibilityHint = "左右滑动移动光标" }
                }
                button.style(key, state: state)
            }
        }
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard !grid.isEmpty else { return }
        let h = bounds.height / CGFloat(grid.count)
        let side = min(78, max(48, bounds.width * 0.18))
        if !pad.isHidden {
            pad.frame = CGRect(x: 2, y: 2, width: max(0, bounds.width - side - 4), height: max(0, h * 3 - 4))
        }
        for r in grid.indices {
            let row = grid[r]
            let inset: CGFloat = r == 1 && row.count == 9 ? bounds.width * 0.05 : 0
            let penTool = !pad.isHidden && r < 3
            let unit = (penTool ? side : bounds.width - 2 * inset) / CGFloat(row.reduce(0.0) { $0 + $1.weight })
            var x = penTool ? bounds.width - side : inset
            for c in row.indices {
                let width = CGFloat(row[c].weight) * unit
                let button = buttons[r][c]
                let cell = CGRect(x: x, y: CGFloat(r) * h, width: width, height: h)
                button.frame = cell.insetBy(dx: bounds.width < 360 ? 2 : 3, dy: h < 42 ? 2 : 3.5).integral
                button.touchCell = cell.offsetBy(dx: -button.frame.minX, dy: -button.frame.minY)
                button.layer.shadowPath = UIBezierPath(roundedRect: button.bounds, cornerRadius: 8).cgPath
                x += width
            }
        }
    }

    private func action(_ button: UIButton) -> Action? {
        let r = button.tag / 100, c = button.tag % 100
        guard buttons.indices.contains(r), buttons[r].indices.contains(c), buttons[r][c] === button else { return nil }
        return grid[r][c].action
    }

    private func letter(at point: CGPoint) -> String? {
        for row in buttons.prefix(3) {
            for key in row where key.frame.insetBy(dx: -3, dy: -3).contains(point) {
                if case .letter(let value) = action(key) { return value }
            }
        }
        return nil
    }

    private func clearTrail() {
        trail.removeFromSuperlayer()
        trail.path = nil
        trailPoints.removeAll()
    }

    private func track(_ touch: UITouch, event: UIEvent?, from button: UIButton) {
        let id = ObjectIdentifier(touch)
        let point = touch.location(in: self)
        if touch.phase == .began {
            guard case .letter(let key) = action(button) else { return }
            traces[id] = GlideTrace(key: key, at: point, pitch: bounds.width / 10)
            button.alpha = 0.56
            clearTrail()
            trailPoints.append(point)
            return
        }
        guard var trace = traces[id] else { return }
        if touch.phase == .cancelled {
            cancelTouches()
            onAction?(.discard)
            return
        }
        for sample in event?.coalescedTouches(for: touch) ?? [touch] {
            let location = sample.location(in: self)
            trace.move(to: location, keyAt: letter(at:))
            trailPoints.append(location)
        }
        trace.move(to: point, keyAt: letter(at:))
        if touch.phase == .ended {
            button.alpha = 1
            traces.removeValue(forKey: id)
            clearTrail()
            guard bounds.contains(point), let result = trace.result else { return }
            if case .glide = result, letter(at: point) == nil { return }
            onAction?(result)
        } else {
            traces[id] = trace
            if trailPoints.count > 96 { trailPoints.removeFirst(trailPoints.count - 96) }
            let path = UIBezierPath()
            if let first = trailPoints.first { path.move(to: first) }
            for point in trailPoints.dropFirst() { path.addLine(to: point) }
            trail.fillColor = nil
            trail.strokeColor = MobilePalette.accent.resolvedColor(with: traitCollection).withAlphaComponent(0.65).cgColor
            trail.lineWidth = 5
            trail.lineCap = .round
            trail.lineJoin = .round
            trail.path = path.cgPath
            if trail.superlayer == nil { layer.addSublayer(trail) }
        }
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
              (button.currentTitle ?? "") == title else { return }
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
            button.tintColor = index == 0 ? MobilePalette.accent : MobilePalette.ink
            button.titleLabel?.textAlignment = .center
            button.titleLabel?.numberOfLines = wrap ? 0 : (subtitle.isEmpty ? 1 : 2)
            button.titleLabel?.font = .systemFont(ofSize: subtitle.isEmpty ? 18 : 15, weight: index == 0 ? .semibold : .regular)
            button.titleLabel?.lineBreakMode = wrap ? .byCharWrapping : .byTruncatingTail
            button.setTitle(item.text + (subtitle.isEmpty ? "" : "\n" + subtitle), for: .normal)
            if wrap {
                button.backgroundColor = index == 0 ? MobilePalette.selection : MobilePalette.key
                button.layer.cornerRadius = 9
            }
            button.addAction(UIAction { _ in choose(index) }, for: .touchUpInside)
            let width = max(44, button.sizeThatFits(CGSize(width: 2048, height: 80)).width + 18)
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
            let height = wrap ? max(44, buttons[i].sizeThatFits(CGSize(width: max(1, width - 4), height: 400)).height + 8) : bounds.height
            let cell = CGRect(x: x, y: y, width: width, height: height)
            buttons[i].frame = wrap ? cell.insetBy(dx: 2, dy: 2) : cell
            line = max(line, height)
            x += width
        }
        let size = CGSize(width: wrap ? bounds.width : x, height: wrap ? y + line : bounds.height)
        if contentSize != size { contentSize = size }
    }
}

@MainActor
private final class WritingPad: UIView {
    var onAction: ((TypingLayout.Action) -> Void)?
    private var strokes: [[CGPoint]] = []
    private var pending: [CGPoint] = []
    private var active: UITouch?
    var tracing: Bool { active != nil }

    func display(_ value: [[CGPoint]]) {
        guard strokes != value else { return }
        strokes = value
        setNeedsDisplay()
    }

    func cancel() {
        active = nil
        pending.removeAll()
        setNeedsDisplay()
    }

    private func add(_ touch: UITouch) {
        guard bounds.width > 0, bounds.height > 0 else { return }
        let p = touch.location(in: self)
        let point = CGPoint(x: min(1, max(0, p.x / bounds.width)), y: min(1, max(0, p.y / bounds.height)))
        guard pending.last != point else { return }
        if pending.count == 512 { pending = Handwriting.sample(pending, limit: 256) }
        pending.append(point)
        setNeedsDisplay()
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard active == nil, let touch = touches.first else { return }
        active = touch
        add(touch)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let active, touches.contains(active) else { return }
        for touch in event?.coalescedTouches(for: active) ?? [active] { add(touch) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let active, touches.contains(active) else { return }
        touchesMoved(touches, with: event)
        add(active)
        let stroke = pending
        cancel()
        onAction?(.pen(stroke))
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard active != nil else { return }
        cancel()
        onAction?(.discard)
    }

    override func draw(_ rect: CGRect) {
        let grid = UIBezierPath()
        grid.move(to: CGPoint(x: bounds.midX, y: 0))
        grid.addLine(to: CGPoint(x: bounds.midX, y: bounds.height))
        grid.move(to: CGPoint(x: 0, y: bounds.midY))
        grid.addLine(to: CGPoint(x: bounds.width, y: bounds.midY))
        grid.setLineDash([4, 4], count: 2, phase: 0)
        UIColor.separator.setStroke()
        grid.stroke()
        if strokes.isEmpty && pending.isEmpty {
            let label = NSAttributedString(string: "按笔顺写一个字", attributes: [
                .font: UIFont.systemFont(ofSize: 17), .foregroundColor: UIColor.secondaryLabel
            ])
            let size = label.size()
            label.draw(at: CGPoint(x: bounds.midX - size.width / 2, y: bounds.midY - size.height / 2))
        }
        MobilePalette.ink.setStroke()
        MobilePalette.ink.setFill()
        for stroke in strokes + [pending] where !stroke.isEmpty {
            let path = UIBezierPath()
            path.lineWidth = 3.5
            path.lineCapStyle = .round
            path.lineJoinStyle = .round
            for (index, point) in stroke.enumerated() {
                let p = CGPoint(x: point.x * bounds.width, y: point.y * bounds.height)
                if stroke.count == 1 {
                    UIBezierPath(ovalIn: CGRect(x: p.x - 2, y: p.y - 2, width: 4, height: 4)).fill()
                } else if index == 0 { path.move(to: p) }
                else { path.addLine(to: p) }
            }
            path.stroke()
        }
    }
}
