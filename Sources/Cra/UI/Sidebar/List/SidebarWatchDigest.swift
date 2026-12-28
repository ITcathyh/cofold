import AppKit

@MainActor
enum SidebarWatchDigest {
    static func group(for tab: UUID, store: SidebarStore, allowsLive: Bool = true) -> UUID? {
        guard let parent = store.item(tab)?.parentID.flatMap(store.item) else { return nil }
        let group = parent.isSplit ? parent.parentID.flatMap(store.item) : parent
        guard let group, group.isTabGroup || group.isFolder && (allowsLive || !group.isLiveFolder) else { return nil }
        return group.id
    }

    /// The watch cap is ten. Read the list once and map watched tab addresses to the groups in this space.
    static func groups(in space: UUID, store: SidebarStore) -> [UUID: [PageWatch]] {
        guard !store.isIncognito(space: space), !store.isLocked(space: space) else { return [:] }
        let profile = store.profileID(space: space)
        let watches = PageWatchService.shared.watches.watches.filter { $0.profileID == profile }
        guard !watches.isEmpty else { return [:] }
        var groups: [UUID: [PageWatch]] = [:]
        func add(_ watch: PageWatch, to group: UUID) {
            guard groups[group]?.contains(where: { $0.id == watch.id }) != true else { return }
            groups[group, default: []].append(watch)
        }
        for watch in watches {
            if let group = watch.sourceGroupID, store.spaceID(ofItem: group) == space {
                add(watch, to: group)
            }
        }
        for tab in store.visibleTabs(in: space) {
            guard let url = tab.tab?.url, let watch = watches.first(where: { $0.isPage(url) }),
                  let group = group(for: tab.id, store: store) else { continue }
            add(watch, to: group)
        }
        return groups
    }

    static func addMenu(to menu: NSMenu, group: UUID, list: SpaceListView) {
        guard let space = list.store.spaceID(ofItem: group), let watches = groups(in: space, store: list.store)[group],
              !watches.isEmpty else { return }
        addMenu(to: menu, watches: watches, allowed: { [weak list] in list?.store.isLocked(item: group) == false },
                now: list.store.clock.now)
    }

    static func addMenu(to menu: NSMenu, tab: SidebarItem, list: SpaceListView) {
        guard !list.store.isIncognito(item: tab.id), !list.store.isLocked(item: tab.id), let url = tab.tab?.url,
              let watch = PageWatchService.shared.watch(url: url, profileID: list.store.profileID(item: tab.id)) else { return }
        addMenu(to: menu, watches: [watch], allowed: { [weak list] in list?.store.isLocked(item: tab.id) == false },
                now: list.store.clock.now)
    }

    private static func addMenu(to menu: NSMenu, watches: [PageWatch], allowed: @escaping () -> Bool, now: Date) {
        let service = PageWatchService.shared
        let title = watches.contains { !$0.updates.isEmpty } ? L10n.tr("Watched Pages Have Updates") : L10n.tr("Watched Pages")
        let entry = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        let digest = NSMenu(title: title)
        digest.autoenablesItems = false
        for watch in watches {
            let source = NSMenuItem(title: PageWatchStatus.name(watch), action: nil, keyEquivalent: "")
            let details = NSMenu(title: source.title)
            details.autoenablesItems = false
            source.submenu = details
            digest.addItem(source)
            let status = NSMenuItem(title: PageWatchStatus.line(for: watch, now: now), action: nil, keyEquivalent: "")
            status.isEnabled = false
            details.addItem(status)
            let updates = watch.updates
            for event in updates.reversed() {
                let line = PageWatchStatus.updateLine(event, now: now)
                let row = NSMenuItem(title: String(line.prefix(110)), action: nil, keyEquivalent: "")
                row.toolTip = line
                row.isEnabled = false
                details.addItem(row)
            }
            details.addItem(.separator())
            MenuItems.add(details, L10n.tr("Mark Updates as Read"), enabled: !updates.isEmpty) {
                guard allowed() else { return }
                service.markRead(id: watch.id, events: updates)
            }
            MenuItems.add(details, watch.isPaused ? L10n.tr("Resume Watching") : L10n.tr("Pause Watching")) {
                guard allowed() else { return }
                service.setPaused(id: watch.id, !watch.isPaused)
            }
            MenuItems.add(details, L10n.tr("Open Watched Page")) {
                guard allowed(), let app = NSApp.delegate as? AppDelegate else { return }
                app.openWatchedPage(watch.url, profileID: watch.profileID)
            }
        }
        entry.submenu = digest
        menu.addItem(entry)
    }
}
