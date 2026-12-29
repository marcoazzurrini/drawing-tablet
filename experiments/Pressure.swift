import AppKit

// In-memory only. No event is posted, and no tablet is required.
for kind in [CGEventType.leftMouseDragged, .tabletPointer] {
    var appKit = Set<Float>()
    var quartz = Set<Double>()
    var reversals = 0
    var previous: Float = 0
    for i in 0...4095 {
        let pressure = Double(i) / 4095
        guard let event = CGEvent(mouseEventSource: nil, mouseType: .leftMouseDragged,
                                  mouseCursorPosition: CGPoint(x: 120, y: 150), mouseButton: .left)
        else { fatalError("Cannot create mouse event") }
        event.type = kind
        event.setIntegerValueField(.mouseEventSubtype, value: Int64(NSEvent.EventSubtype.tabletPoint.rawValue))
        event.setDoubleValueField(.mouseEventPressure, value: pressure)
        event.setDoubleValueField(.tabletEventPointPressure, value: pressure)
        guard let converted = NSEvent(cgEvent: event) else { fatalError("Cannot convert event") }
        let value = converted.pressure
        if value < previous { reversals += 1 }
        previous = value
        appKit.insert(value)
        quartz.insert(event.getDoubleValueField(.tabletEventPointPressure))
    }
    let label = kind == .tabletPointer ? "tabletPointer" : "leftMouseDragged"
    print("\(label) — Quartz tablet field \(quartz.count), AppKit pressure \(appKit.count), decreases \(reversals)")
}
