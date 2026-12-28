import Foundation

/// Read permission and results belong to a selected page and one request, independently of other participants.
public struct PageComparison: Sendable {
    public enum State: Equatable, Sendable {
        case ready
        case reading(UUID)
        case captured(AskOnPagePrompt.Page)
        case unavailable
        case stopped
        case excluded
    }

    public private(set) var states: [UUID: State]
    public private(set) var hasStarted = false

    public init(pages: [UUID: Bool]) {
        states = pages.mapValues { $0 ? .ready : .unavailable }
    }

    /// Start with two comparable pages, then let the user add any unread pages as they finish loading.
    public func canRead(_ available: [UUID]) -> Bool {
        guard !isReading else { return false }
        let minimum = hasStarted ? 1 : 2
        return Set(available.filter(isUnread)).count >= minimum
    }

    public mutating func beginRead(_ available: [UUID]) -> [(id: UUID, token: UUID)] {
        guard canRead(available) else { return [] }
        hasStarted = true
        return available.compactMap { id in begin(id).map { (id, $0) } }
    }

    public func isUnread(_ id: UUID) -> Bool {
        states[id] == .ready || states[id] == .stopped
    }

    public mutating func begin(_ id: UUID) -> UUID? {
        guard isUnread(id) else { return nil }
        let token = UUID()
        states[id] = .reading(token)
        return token
    }

    public func permits(_ id: UUID, token: UUID) -> Bool { states[id] == .reading(token) }

    public mutating func finish(_ id: UUID, token: UUID, page: AskOnPagePrompt.Page?) {
        guard permits(id, token: token) else { return }
        states[id] = page.map(State.captured) ?? .unavailable
    }

    public mutating func exclude(_ id: UUID) {
        if states[id] != nil { states[id] = .excluded }
    }

    public var isReading: Bool {
        states.values.contains { if case .reading = $0 { return true }; return false }
    }

    public mutating func stop() {
        for (id, state) in states {
            if case .reading = state { states[id] = .stopped }
        }
    }

    /// A literal field label applies to each page equally. Return text from that page with units as written.
    public static func excerpt(for field: String, in text: String) -> String? {
        let label = AskOnPage.normalized(field)
        guard !label.isEmpty else { return nil }
        let lines = text.split(whereSeparator: \.isNewline).map { AskOnPage.normalized(String($0)) }.filter { !$0.isEmpty }
        for (index, line) in lines.enumerated() {
            guard let match = line.range(of: label, options: [.caseInsensitive, .diacriticInsensitive]) else { continue }
            let start = line.distance(from: line.startIndex, to: match.lowerBound)
            let quote = AskOnPage.prefix(String(line.dropFirst(max(0, start - 80))), maximumBytes: 650)
            if line.compare(label, options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame, index + 1 < lines.count {
                // Table cells and definition lists often put the label and its value on separate lines.
                return AskOnPage.prefix(line + " " + lines[index + 1], maximumBytes: 650)
            }
            return quote
        }
        return nil
    }
}
