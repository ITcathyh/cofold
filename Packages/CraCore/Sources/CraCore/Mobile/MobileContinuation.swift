import Foundation

/// A view over the last synced sidebar. Opening a page on the phone never writes a split back.
public struct MobileContinuation: Identifiable, Equatable {
    public struct Page: Identifiable, Equatable {
        public let id: UUID
        public let title: String
        public let url: String
        fileprivate let lastActive: Date?
    }

    public let id: UUID
    public let space: UUID
    public let title: String
    public let isSplit: Bool
    public let pages: [Page]
    public let active: UUID?

    public static func groups(in doc: SidebarDocument, space: UUID, locked: Set<UUID>) -> [Self] {
        guard let owner = doc.spaces.first(where: { $0.id == space }), !locked.contains(space),
              !owner.isLockable, owner.standaloneWindowID == nil, owner.theme != .incognito else { return [] }
        let items = Dictionary(doc.items.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var groups: [Self] = []
        var seen = Set<UUID>()
        func walk(_ id: UUID, parent: UUID, depth: Int) -> [Page] {
            guard depth < 64, seen.insert(id).inserted, let item = items[id], item.parentID == parent, !item.isLiveFolder else { return [] }
            if let tab = item.tab {
                guard SidebarBackup.allows(tab.url) else { return [] }
                return [Page(id: id, title: item.displayTitle, url: tab.url, lastActive: tab.timeLastActiveAt)]
            }
            guard item.isSplit || item.isFolder else { return [] }
            let pages = item.children.flatMap { walk($0, parent: id, depth: depth + 1) }
            if !pages.isEmpty {
                let focus = item.split?.focusTabID.flatMap { focused in pages.first { $0.id == focused } }
                let latest = pages.filter { $0.lastActive != nil }.max { ($0.lastActive ?? .distantPast) < ($1.lastActive ?? .distantPast) }
                groups.append(Self(id: id, space: space, title: item.displayTitle, isSplit: item.isSplit,
                                   pages: pages, active: (focus ?? latest)?.id))
            }
            return pages
        }
        for root in [owner.pinnedContainerID, owner.todayContainerID] {
            guard let container = items[root], container.container?.spaceID == space else { continue }
            for child in container.children { _ = walk(child, parent: root, depth: 0) }
        }
        return groups
    }

    /// Only identifiers travel back. The Mac must resolve them against its current, unlocked sidebar.
    public func resume(at date: Date) -> PhonePins.Request {
        PhonePins.Request(id: UUID(), action: .resumeGroup, createdAt: date, spaceID: space, folderID: id, tabID: active ?? pages.first?.id)
    }

    public static func resolve(_ request: PhonePins.Request, in doc: SidebarDocument, locked: Set<UUID>) -> Self? {
        guard request.action == .resumeGroup, let space = request.spaceID, let group = request.folderID, let tab = request.tabID else { return nil }
        return groups(in: doc, space: space, locked: locked).first { $0.id == group && $0.pages.contains { $0.id == tab } }
    }
}
