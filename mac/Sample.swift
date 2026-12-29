import Foundation

struct Sample {
    let number: UInt64
    let stroke: UInt32
    let state: UInt8
    let x, y, pressure: Float
    let side: Bool

    init?(_ bytes: Data) {
        guard bytes.count == 26 else { return nil }
        func read<T: FixedWidthInteger>(_ offset: Int) -> T {
            bytes.withUnsafeBytes { T(bigEndian: $0.loadUnaligned(fromByteOffset: offset, as: T.self)) }
        }
        number = read(0)
        stroke = read(8)
        state = read(12)
        x = Float(bitPattern: read(13))
        y = Float(bitPattern: read(17))
        pressure = Float(bitPattern: read(21))
        let flags: UInt8 = read(25)
        side = flags == 1
        guard state <= 2, flags <= 1, (0...1).contains(x), (0...1).contains(y),
              (0...1).contains(pressure) else { return nil }
    }

    func sameInput(as other: Sample?) -> Bool {
        guard let other else { return false }
        return stroke == other.stroke && state == other.state && side == other.side &&
            x == other.x && y == other.y && pressure == other.pressure
    }
}
