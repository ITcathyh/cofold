import AppKit
import CraEngine

extension MainWindowController {
    func canExcerpt(_ id: UUID) -> Bool {
        guard let rt = browsers.runtime(for: id) else { return false }
        return !rt.discarded && !rt.browser.isIncognito && !store.isIncognito(item: id) && !store.isLocked(item: id)
            && Easel.excerptAddress(rt.browser.currentURL) != nil
    }

    var activePageID: UUID? { currentComparison?.focus ?? selectedTabID }
    var canExcerptSelection: Bool { activePageID.map(canExcerpt) == true }

    func addSelectionToEasel(_ id: UUID? = nil, choose: ((Easel.Link, UUID?) -> Void)? = nil) {
        guard let id = id ?? activePageID, canExcerpt(id), let rt = browsers.runtime(for: id),
              let sourceURL = Easel.excerptAddress(rt.browser.currentURL), let space = store.spaceID(ofItem: id) else { return }
        let revision = rt.navigationRevision
        let captured = store.clock.now
        let source = Easel.Excerpt.Source(tabID: id, spaceID: space, profileID: store.profileID(item: id),
                                          containerID: store.container(ofItem: id)?.id)
        let title = rt.browser.currentTitle
        let keep: (ReadingPosition?) -> Void = { [weak self, weak rt] position in
            guard let self, let rt, self.browsers.runtime(for: id) === rt, self.activePageID == id,
                  rt.navigationRevision == revision, rt.browser.currentURL == sourceURL, self.canExcerpt(id) else { return }
            guard let position, let excerpt = Easel.Excerpt(position: position, captured: captured, source: source) else {
                self.showToast(L10n.tr("Select readable text to add to an Easel"))
                return
            }
            var link = Easel.Link(url: sourceURL, title: title, summary: excerpt.text)
            link.excerpt = excerpt
            let group = SidebarWatchDigest.group(for: id, store: self.store, allowsLive: false)
            if let choose { choose(link, group) }
            else { self.showExcerptDestinations(link, group: group) }
        }
        if let reader = rt.reader as? ReaderOverlayView {
            reader.readPosition(keep)
        } else {
            browsers.readingScript(id, ReadingPosition.captureScript) { keep(ReadingPosition.read($0)) }
        }
    }

    private func showExcerptDestinations(_ link: Easel.Link, group: UUID?) {
        guard let window, let content = window.contentView, let source = link.excerpt?.source else { return }
        let menu = NSMenu()
        let profile = source.profileID
        let tabs = store.allTabs()
        if let group, let item = store.item(group) {
            menu.addItem(BlockMenuItem(title: L10n.tr("Add to “\(item.displayTitle)” Easel")) { [weak self] in
                self?.saveExcerpt(link, group: group)
            })
        }
        menu.addItem(BlockMenuItem(title: L10n.tr("New Easel")) { [weak self] in self?.saveExcerpt(link) })
        let existing = EaselFiles.all().filter { entry in
            let uses = tabs.filter { $0.tab?.url == Easel(id: entry.id).url }
            return uses.allSatisfy { !store.isLocked(item: $0.id) && store.profileID(item: $0.id) == profile }
        }
        if !existing.isEmpty { menu.addItem(.separator()) }
        for entry in existing {
            menu.addItem(BlockMenuItem(title: entry.title) { [weak self] in self?.saveExcerpt(link, easelID: entry.id) })
        }
        let frame = commandPageScreenRect.map { content.convert(window.convertFromScreen($0), from: nil) } ?? content.bounds
        let edge = content.isFlipped ? frame.minY : frame.maxY
        menu.popUp(positioning: nil, at: NSPoint(x: frame.midX, y: edge), in: content)
    }

    @discardableResult
    func saveExcerpt(_ link: Easel.Link, group: UUID? = nil, easelID: UUID? = nil) -> Easel? {
        guard let excerpt = link.excerpt, let source = excerpt.source, canExcerpt(source.tabID),
              store.profileID(item: source.tabID) == source.profileID, store.spaceID(ofItem: source.tabID) == source.spaceID,
              store.container(ofItem: source.tabID)?.id == source.containerID,
              browsers.runtime(for: source.tabID)?.browser.currentURL == link.url else { return nil }
        if let group,
           SidebarWatchDigest.group(for: source.tabID, store: store, allowsLive: false) != group || store.isLocked(item: group) { return nil }
        let groupEasel = group.flatMap { group in store.tabs(under: group).lazy.compactMap { $0.tab.flatMap { Easel.id(fromURL: $0.url) } }.first }
        let destination = easelID ?? groupEasel
        let destinationTabs = destination.map { id in store.allTabs().filter { $0.tab?.url == Easel(id: id).url } } ?? []
        guard destinationTabs.allSatisfy({ !store.isLocked(item: $0.id) && store.profileID(item: $0.id) == source.profileID }),
              let easel = EaselFiles.add(excerpt: excerpt, url: link.url, title: link.title ?? link.host, to: destination,
                                        newTitle: group.flatMap { store.item($0)?.displayTitle }) else {
            showToast(L10n.tr("Cra Couldn’t Save the Excerpt"))
            return nil
        }
        showToast(L10n.tr("Added Excerpt to “\(easel.title)”"), action: .init(title: L10n.tr("Open Easel")) { [weak self] in
            self?.openExcerptEasel(easel, source: source, group: group)
        })
        // Keep the group’s Easel in that group so subsequent excerpts can find it without a second registry.
        if let group, destination == nil {
            store.createTab(url: easel.url, title: easel.title, in: source.spaceID, select: false, parent: group, window: windowID)
        }
        return easel
    }

    private func openExcerptEasel(_ easel: Easel, source: Easel.Excerpt.Source, group: UUID?) {
        guard !store.isLocked(space: source.spaceID), store.orderedSpaces.contains(where: { $0.id == source.spaceID }),
              store.profileID(space: source.spaceID) == source.profileID else { return }
        if let tab = store.allTabs().first(where: { $0.tab?.url == easel.url && !store.isLocked(item: $0.id)
            && store.profileID(item: $0.id) == source.profileID }), let space = store.spaceID(ofItem: tab.id) {
            let target = app.useNormalWindow(forSpace: space)
            store.selectTab(tab.id, in: space, window: target.windowID)
            target.showWindow(nil)
        } else {
            let parent = group.flatMap { store.item($0) != nil ? $0 : nil }
            let target = app.useNormalWindow(forSpace: source.spaceID)
            store.createTab(url: easel.url, title: easel.title, in: source.spaceID, select: true, parent: parent, window: target.windowID)
        }
    }

    func debugExcerpt(_ action: String) {
        switch action {
        case "save":
            addSelectionToEasel { [weak self] link, group in
                guard let self, let easel = self.saveExcerpt(link, group: group) else {
                    return CraLog.note("reading excerpt: no save")
                }
                let hasSource = link.excerpt?.source != nil
                CraLog.note("reading excerpt saved: source=\(hasSource ? 1 : 0) chars=\(link.excerpt?.text.count ?? 0)")
                if let source = link.excerpt?.source { self.openExcerptEasel(easel, source: source, group: group) }
            }
        case "openSource":
            guard let url = currentBrowser?.currentURL, let id = Easel.id(fromURL: url),
                  let item = EaselFiles.current(id).items.last, case .link(let link) = item.kind, link.excerpt != nil else {
                return CraLog.note("reading excerpt: no source")
            }
            app.openExcerptSource(link, from: window)
        default:
            break
        }
    }

    var canShowOriginalPage: Bool {
        activePageID.flatMap { browsers.runtime(for: $0)?.translation }.map { $0.translated || $0.pending } == true
    }

    func showOriginalPage(_ id: UUID? = nil) {
        guard let id = id ?? activePageID else { return }
        closeReader(id) { [weak self] in self?.browsers.revertTranslation(id) }
    }
}

extension AppDelegate {
    func openExcerptSource(_ link: Easel.Link, from window: NSWindow?) {
        guard let excerpt = link.excerpt, let url = Easel.excerptAddress(link.url) else { return }
        let front: MainWindowController? = mainWindows.first(where: { $0.window === window }) ?? main
        guard let front, !front.isIncognito, !store.isLocked(space: front.focusedSpaceID) else { return }
        let source = excerpt.source
        let space = source?.spaceID ?? front.focusedSpaceID
        guard store.orderedSpaces.contains(where: { $0.id == space }),
              !store.isLocked(space: space), !store.isIncognito(space: space),
              source == nil || store.profileID(space: space) == source?.profileID,
              source?.containerID == nil || store.container(source?.containerID)?.profileID == source?.profileID
                  && store.container(source?.containerID) != nil else {
            front.showToast(L10n.tr("The excerpt’s original space or sign-in is unavailable"))
            return
        }
        let target = useNormalWindow(forSpace: space)
        let originalTab = source.flatMap { source in
            store.item(source.tabID).flatMap { item -> SidebarItem? in
                guard let tab = item.tab, !store.isLocked(item: item.id),
                      store.spaceID(ofItem: item.id) == space, store.container(ofItem: item.id)?.id == source.containerID,
                      ReadingPosition.samePage(tab.url, url) else { return nil }
                return item
            }
        }
        let tab: SidebarItem
        if let originalTab {
            tab = originalTab
            store.selectTab(tab.id, in: space, window: target.windowID)
        } else {
            tab = store.createTab(url: url, in: space, select: true, window: target.windowID, container: source?.containerID)
        }
        target.showWindow(nil)
        target.refresh()
        guard let position = excerpt.position, position.hasPosition, let browsers = target.browsers else { return }
        target.closeReader(tab.id, preservePosition: false)
        browsers.restoreExcerptWhenLoaded(tab.id, url: url, position: position)
        if let rt = browsers.runtime(for: tab.id), !rt.browser.isLoading, ReadingPosition.samePage(rt.browser.currentURL, url) {
            browsers.finishReadingJump(tab.id, url: rt.browser.currentURL)
        }
    }
}
