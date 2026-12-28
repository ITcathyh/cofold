import Foundation

/// Membership is attached only when the page actually enters the archive. One member carries the layout,
/// so a thousand-tab folder stores its child list once. Neither the layout nor the pending close copies a tab.
public struct ArchiveBatch: Codable, Equatable {
    public let id: UUID
    public let title: String?
    public let saved: Bool
    public var layout: Layout?

    public init(id: UUID = UUID(), title: String?, saved: Bool = false, layout: Layout) {
        self.id = id
        self.title = title
        self.saved = saved
        self.layout = layout
    }

    public struct Layout: Codable, Equatable {
        public var groups: [ReopenClosedGroup.Record]
        public let front: UUID?
        public let picks: Bool
        /// A single restore keeps ⇧⌘T in single-tab mode. Explicit Restore Group can still bring back the rest.
        /// Only reuse a restored page in its original space, under the parent where Restore put it.
        public var returned: [UUID: UUID] = [:]

        public init(groups: [ReopenClosedGroup.Record], front: UUID?, picks: Bool = false) {
            self.groups = groups
            self.front = front
            self.picks = picks
        }
    }

    /// Move a removed carrier's layout to a survivor. Never infer membership from a URL or just a tab id:
    /// closing a page again produces a different batch, even when the tab is the same.
    public static func preservingLayouts(in remaining: [ArchivedItem], from removed: [ArchivedItem]) -> [ArchivedItem] {
        var lost: [UUID: Layout] = [:]
        for entry in removed {
            if let batch = entry.batch, let layout = batch.layout { lost[batch.id] = layout }
        }
        guard !lost.isEmpty else { return remaining }
        var result = remaining
        for i in remaining.indices {
            if let id = remaining[i].closeBatchID, let layout = lost.removeValue(forKey: id) {
                result[i].batch?.layout = layout
                if lost.isEmpty { break }
            }
        }
        return result
    }
}
