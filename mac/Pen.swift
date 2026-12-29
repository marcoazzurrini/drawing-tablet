import AppKit

final class Pen {
    private let bounds = CGDisplayBounds(CGMainDisplayID())
    private var down = false
    private var stroke: UInt32 = 0
    private var location = CGPoint.zero
    let dryRun: Bool
    init(dryRun: Bool) { self.dryRun = dryRun }

    func apply(_ p: Sample) {
        if down && (p.state != 2 || stroke != p.stroke) { release() }
        guard p.state != 0 else { return }
        location = CGPoint(x: bounds.minX + CGFloat(p.x) * (bounds.width - 1),
                           y: bounds.minY + CGFloat(p.y) * (bounds.height - 1))
        let type: CGEventType = p.state == 2 ? (down ? .leftMouseDragged : .leftMouseDown) : .mouseMoved
        down = p.state == 2
        stroke = p.stroke
        post(type, down ? Double(p.pressure) : 0)
    }

    func release() {
        if down { down = false; post(.leftMouseUp, 0) }
    }

    private func post(_ type: CGEventType, _ pressure: Double) {
        if dryRun { print("event", type.rawValue, pressure); fflush(stdout); return }
        guard let e = CGEvent(mouseEventSource: nil, mouseType: type,
                              mouseCursorPosition: location, mouseButton: .left) else { return }
        e.setIntegerValueField(.mouseEventSubtype, value: Int64(NSEvent.EventSubtype.tabletPoint.rawValue))
        e.setIntegerValueField(.tabletEventDeviceID, value: 1)
        e.setIntegerValueField(.tabletEventPointButtons, value: down ? 1 : 0)
        e.setIntegerValueField(.tabletEventPointX, value: Int64(location.x * 16))
        e.setIntegerValueField(.tabletEventPointY, value: Int64(location.y * 16))
        e.setDoubleValueField(.mouseEventPressure, value: pressure)
        e.setDoubleValueField(.tabletEventPointPressure, value: pressure)
        e.post(tap: .cghidEventTap)
    }
}
