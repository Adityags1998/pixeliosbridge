import Foundation

struct ActivitySnapshot: Codable, Equatable {
    let date: Date
    let steps: Int?
    let metres: Int?

    init?(payload: Data, now: Date = Date()) {
        guard payload.count == 12 else { return nil }
        let bytes = Array(payload)
        func word(_ index: Int) -> UInt32 {
            var value: UInt32 = 0
            for offset in 0..<4 {
                value |= UInt32(bytes[index + offset]) << (offset * 8)
            }
            return value
        }
        let timestamp = Date(timeIntervalSince1970: Double(word(0)))
        let count = Int(Int32(bitPattern: word(4)))
        let distance = Int(Int32(bitPattern: word(8)))
        guard (-172800...600).contains(timestamp.timeIntervalSince(now)),
              (-1...500000).contains(count), (-1...1000000).contains(distance),
              count >= 0 || distance >= 0 else { return nil }
        date = timestamp
        steps = count < 0 ? nil : count
        metres = distance < 0 ? nil : distance
    }
}

extension ActivitySnapshot {
    static func merging(_ latest: ActivitySnapshot, into days: [ActivitySnapshot],
                        calendar: Calendar = .current) -> [ActivitySnapshot] {
        let others = days.filter { !calendar.isDate($0.date, inSameDayAs: latest.date) }
        if days.contains(where: { $0.date > latest.date && calendar.isDate($0.date, inSameDayAs: latest.date) }) {
            return days
        }
        return Array((others + [latest]).sorted { $0.date > $1.date }.prefix(7))
    }
}
