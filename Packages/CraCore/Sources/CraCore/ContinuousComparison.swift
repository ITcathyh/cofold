import Foundation

/// The temporary pane belongs to a window. Only pages explicitly kept become sidebar tabs.
public struct ContinuousComparison {
    public let source: UUID
    public let space: UUID
    public var preview: UUID?
    public var latestKept: UUID?
    public var group: UUID?
    public var focus: UUID
    public var sourceFraction: Double
    public var pendingURL: String?
    public var closing = false

    public init(source: UUID, space: UUID, sourceFraction: Double = 0.5) {
        self.source = source
        self.space = space
        self.focus = source
        self.sourceFraction = sourceFraction
    }

    public mutating func keep(in group: UUID) {
        guard let preview else { return }
        self.group = group
        latestKept = preview
        self.preview = nil
    }

    public static func previewsLink(_ address: String, from source: String, plainClick: Bool) -> Bool {
        guard plainClick, let url = URLComponents(string: address),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              url.host?.isEmpty == false else { return false }
        var destination = url
        var origin = URLComponents(string: source)
        destination.fragment = nil
        origin?.fragment = nil
        return destination != origin
    }

    /// A narrow pair keeps both tabs alive and displays the focused one at full width.
    public static func showsOnePane(width: CGFloat) -> Bool { width < 580 }

    public static func canReplace(interacted: Bool, edited: Bool, activeMedia: Bool) -> Bool {
        !interacted && !edited && !activeMedia
    }
}
