import Foundation

/// The first sync has no shared history. Names alone never identify a space or a browser profile.
/// A locked space on either side hides that identity on both sides of the comparison.
public struct SyncComparison {
    public struct Row: Identifiable {
        public enum Difference { case onlyHere, sameName, same, changed }
        public let id: UUID
        public let name: String
        public let profile: String
        public let tabs: Int
        public let difference: Difference
    }

    public let local: [Row]
    public let remote: [Row]

    public init(local: SidebarDocument, remote: SidebarDocument) {
        let hidden = Set((local.spaces + remote.spaces).filter { $0.isLockable || $0.theme == .incognito || $0.standaloneWindowID != nil }.map(\.id))
        func visible(_ doc: SidebarDocument) -> [Space] {
            let spaces = Dictionary(doc.spaces.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            return doc.spaceOrder.compactMap { hidden.contains($0) ? nil : spaces[$0] }
        }
        func rows(_ here: SidebarDocument, _ there: SidebarDocument) -> [Row] {
            let items = Dictionary(here.items.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
            let other = Dictionary(there.items.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
            let spaces = visible(there)
            return visible(here).map { space in
                var pending = [space.favoritesContainerID, space.pinnedContainerID, space.todayContainerID]
                var visited = Set<UUID>()
                let match = spaces.first { $0.id == space.id }
                var same = match == space
                var count = 0
                while let id = pending.popLast() {
                    guard visited.insert(id).inserted, let item = items[id] else { continue }
                    if item.isTab { count += 1 }
                    if item != other[id] { same = false }
                    pending += item.children
                }
                let profile = space.profileID.map { id in
                    here.profiles?.first { $0.id == id }?.name ?? L10n.tr("Unknown profile")
                } ?? here.defaultProfileName ?? L10n.tr("Default")
                let namesake = spaces.contains { $0.title.localizedCaseInsensitiveCompare(space.title) == .orderedSame }
                return Row(id: space.id, name: space.title, profile: profile, tabs: count,
                           difference: match == nil ? (namesake ? .sameName : .onlyHere) : (same ? .same : .changed))
            }
        }
        self.local = rows(local, remote)
        self.remote = rows(remote, local)
    }
}

/// A portable sidebar contains just the public structure. Rebuild from the same allowlist on read:
/// no profile, item or container ID in a file can select an existing identity on this Mac.
public struct SidebarBackup {
    private struct File: Codable {
        var version = 1
        let document: SidebarDocument
    }

    public let document: SidebarDocument
    public let skipped: Int

    public func data() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .prettyPrinted]
        return try encoder.encode(File(document: document))
    }

    public static func read(_ data: Data) throws -> SidebarBackup {
        let file = try JSONDecoder().decode(File.self, from: data)
        let doc = file.document
        guard file.version == 1, doc.canRecover(deletedProfiles: []) else { throw CocoaError(.fileReadCorruptFile) }
        let result = SidebarBackup(doc)
        guard result.skipped == 0, result.document.spaces.count == doc.spaces.count, result.document.items.count == doc.items.count,
              result.document.canRecover(deletedProfiles: []) else { throw CocoaError(.fileReadCorruptFile) }
        return result
    }

    public func adding(to existing: SidebarDocument) -> SidebarDocument {
        var result = existing
        result.spaces += document.spaces.map { space in
            var space = space
            space.title = L10n.tr("Restored • \(space.title)")
            return space
        }
        result.spaceOrder += document.spaceOrder
        result.items += document.items
        result.profiles = (result.profiles ?? []) + (document.profiles ?? []).map {
            BrowserProfile(id: $0.id, name: L10n.tr("Restored • \($0.name)"))
        }
        return result
    }

    /// Omit non-web addresses, URL user info and links carrying common authentication parameters.
    public static func allows(_ address: String) -> Bool {
        guard let url = HandoffPage.url(for: address, offTheRecord: false), url.user == nil, url.password == nil,
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return false }
        let fields = [parts.query, parts.fragment].compactMap { $0 }.joined(separator: "&").lowercased()
        return !["token", "session", "password", "passwd", "code=", "auth=", "key=", "signature=", "sig="].contains(where: fields.contains)
    }

    /// Saved batches are restored as pinned folders, never inserted into the destination's archive.
    public struct Saved {
        public let space: UUID
        let folder: SidebarItem
        let items: [UUID: SidebarItem]

        public init(space: UUID, title: String, tabs: [SidebarItem], groups: [ReopenClosedGroup.Record]) {
            self.space = space
            var folder = SidebarItem.folder(title, parent: nil)
            var entries = Dictionary(tabs.filter(\.isTab).map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
            var remaining = Set(entries.keys)
            for group in groups where !remaining.isDisjoint(with: group.archived) {
                guard let restored = ReopenClosedGroup.reopened(group, today: folder.id, pinned: folder.id,
                                                              item: { _ in nil }, inSpace: { _ in false }, inArchive: remaining.contains) else { continue }
                for frame in restored.frames { entries[frame.id] = frame }
                for (id, parent) in restored.rows {
                    entries[id]?.parentID = parent
                    remaining.remove(id)
                }
                folder.children += restored.top
            }
            for tab in tabs where remaining.remove(tab.id) != nil {
                entries[tab.id]?.parentID = folder.id
                folder.children.append(tab.id)
            }
            self.folder = folder
            items = entries
        }
    }

    public init(_ source: SidebarDocument, hiding locked: Set<UUID> = [], saved: [Saved] = []) {
        let items = Dictionary(source.items.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var result = SidebarDocument(spaceOrder: [], spaces: [], items: [], profiles: [])
        var profiles: [UUID?: UUID] = [:]
        var omitted = 0
        func copy(_ id: UUID, from: UUID, to parent: UUID, depth: Int, in items: [UUID: SidebarItem]) -> UUID? {
            guard depth < 64, let original = items[id], original.parentID == from, !original.isLiveFolder else {
                omitted += 1
                return nil
            }
            var item: SidebarItem
            if let tab = original.tab {
                guard Self.allows(tab.url), tab.savedURL.isEmpty || Self.allows(tab.savedURL) else { omitted += 1; return nil }
                var page = TabData(url: tab.url, title: tab.savedTitle)
                page.savedURL = tab.savedURL
                page.homeTitle = tab.homeTitle
                item = .tab(tab.url, parent: parent)
                item.data = .tab(page)
            } else {
                guard original.isSplit || original.isFolder else { omitted += 1; return nil }
                item = original.isSplit ? .split(parent: parent) : .folder("", parent: parent)
                item.tabGroup = original.tabGroup
                item.linkGroup = original.linkGroup
                item.folderSymbol = original.folderSymbol
                item.folderEmoji = original.folderEmoji
                item.folderSystemSymbol = original.folderSystemSymbol
                item.groupColor = original.groupColor
                var ids: [UUID: UUID] = [:]
                for child in original.children {
                    if let new = copy(child, from: id, to: item.id, depth: depth + 1, in: items) {
                        ids[child] = new
                        item.children.append(new)
                    }
                }
                if var split = original.split {
                    if item.children.count < 2 {
                        guard let child = item.children.first, let i = result.items.lastIndex(where: { $0.id == child }) else { return nil }
                        result.items[i].parentID = parent
                        return child
                    }
                    func factors(_ values: [UUID: Double]) -> [UUID: Double] {
                        Dictionary(uniqueKeysWithValues: values.compactMap { key, value in ids[key].map { ($0, value) } })
                    }
                    split.widthFactors = factors(split.widthFactors)
                    split.focusTabID = split.focusTabID.flatMap { ids[$0] }
                    split.timeLastActiveAt = nil
                    if let stacks = split.stacks {
                        let kept = stacks.pruned(to: original.children.filter { ids[$0] != nil })
                        split.stacks = SplitStacks(lines: kept.lines.map { $0.compactMap { ids[$0] } },
                                                   lineFactors: kept.lineFactors, paneFactors: factors(kept.paneFactors))
                    }
                    item.data = .split(split)
                }
            }
            item.title = original.title
            result.items.append(item)
            return item.id
        }
        for id in source.spaceOrder {
            guard let space = source.spaces.first(where: { $0.id == id }), !locked.contains(id),
                  !space.isLockable, space.standaloneWindowID == nil, space.theme != .incognito else { continue }
            let new = UUID()
            func root(_ old: UUID, _ make: (UUID) -> ContainerKind) -> UUID {
                let kind = make(new)
                var container = SidebarItem.container(kind)
                if let original = items[old], original.container == make(id)
                    || original.container == .favorites(spaceID: ContainerKind.sharedFavoritesSpaceID) {
                    container.children = original.children.compactMap { copy($0, from: old, to: container.id, depth: 0, in: items) }
                }
                if case .pinned = kind {
                    for saved in saved where saved.space == id {
                        var folder = saved.folder
                        folder.parentID = container.id
                        folder.children = folder.children.compactMap { copy($0, from: folder.id, to: folder.id, depth: 1, in: saved.items) }
                        guard !folder.children.isEmpty else { continue }
                        container.children.append(folder.id)
                        result.items.append(folder)
                    }
                }
                result.items.append(container)
                return container.id
            }
            if profiles[space.profileID] == nil {
                let profile = UUID()
                profiles[space.profileID] = profile
                let name = source.profiles?.first { $0.id == space.profileID }?.name ?? source.defaultProfileName ?? L10n.tr("Default")
                result.profiles?.append(BrowserProfile(id: profile, name: name))
            }
            result.spaces.append(Space(id: new, title: space.title, emoji: space.emoji, theme: space.theme,
                                       favoritesContainerID: root(space.favoritesContainerID, ContainerKind.favorites),
                                       pinnedContainerID: root(space.pinnedContainerID, ContainerKind.pinned),
                                       todayContainerID: root(space.todayContainerID, ContainerKind.today),
                                       createdAt: Date(), profileID: profiles[space.profileID], symbol: space.symbol))
            result.spaceOrder.append(new)
        }
        document = result
        skipped = omitted
    }
}
