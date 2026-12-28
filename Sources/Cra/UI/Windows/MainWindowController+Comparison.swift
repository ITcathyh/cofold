import AppKit
import CraEngine

extension MainWindowController {
    /// From either pane of a horizontal pair, the left page is the source.
    func comparisonSource(from id: UUID) -> UUID? {
        guard !isStandalone, !store.isLocked(space: focusedSpaceID), let page = store.item(id),
              page.isTab, !page.isEmptyTab else { return nil }
        guard let split = store.splitContaining(id) else { return id }
        guard split.children.count == 2, split.split?.orientation == .horizontal,
              let left = split.children.first, store.item(left)?.isEmptyTab == false else { return nil }
        return left
    }

    func toggleComparison(from id: UUID) {
        if currentComparison != nil {
            finishComparison()
        } else if let source = comparisonSource(from: id) {
            if comparison?.preview != nil {
                showToast(L10n.tr("Return to the comparison source to finish previewing."),
                          action: .init(title: L10n.tr("Return to Source")) { [weak self] in
                              guard let self, let comparison = self.comparison else { return }
                              self.store.selectTab(comparison.source, in: comparison.space, window: self.windowID)
                          })
                return
            }
            let fraction = store.splitContaining(source)?.split?.widthFactors[source] ?? 0.5
            comparison = ContinuousComparison(source: source, space: focusedSpaceID, sourceFraction: fraction)
            refresh(focusPageOnSelectionChange: false)
        }
    }

    var currentComparison: ContinuousComparison? {
        guard let comparison, focusedSpaceID == comparison.space, !store.isLocked(space: comparison.space),
              store.item(comparison.source)?.isTab == true,
              let selected = selectedTabID,
              selected == comparison.source || selected == comparison.latestKept ||
                  (comparison.group == nil && store.splitContaining(comparison.source)?.children.contains(selected) == true) else { return nil }
        return comparison
    }

    var shownComparisonPanes: [UUID]? {
        currentComparison.map { [$0.source] + [comparisonDetail].compactMap { $0 } }
    }

    var comparisonDetail: UUID? {
        guard let comparison = currentComparison else { return nil }
        return comparison.preview ?? comparison.latestKept ??
            store.splitContaining(comparison.source)?.children.first(where: { $0 != comparison.source })
    }

    func loadComparisonAddress(_ url: String, in preview: UUID) {
        guard let session = currentComparison, session.preview == preview, !session.closing,
              let page = browsers.runtime(for: preview)?.browser else { return }
        comparison?.pendingURL = nil
        browsers.noteExplicitNavigation(preview)
        page.loadURL(url)
    }

    func browserManagerCompareLink(_ url: String, fromTab tabID: UUID) -> Bool {
        guard let session = currentComparison, session.source == tabID, !session.closing else { return false }
        // Chromium is in its navigation throttle. The destination must be loaded after it unwinds.
        comparison?.pendingURL = url
        DispatchQueue.main.async { [weak self] in self?.loadComparisonLink(url, from: tabID) }
        return true
    }

    private func loadComparisonLink(_ url: String, from source: UUID) {
        guard let session = currentComparison, session.source == source, session.pendingURL == url, !session.closing else { return }
        if let preview = session.preview {
            // Preserve the instance and its Back/Forward list across candidates.
            browsers.canReplaceComparisonPreview(preview) { [weak self] allowed in
                guard let self, let session = self.currentComparison, session.source == source,
                      session.preview == preview, session.pendingURL == url, !session.closing else { return }
                self.comparison?.pendingURL = nil
                guard allowed, let page = self.browsers.runtime(for: preview)?.browser else {
                    self.showToast(L10n.tr("Keep or close the current preview before opening another link."))
                    return
                }
                self.comparison?.focus = source
                self.refresh(focusPageOnSelectionChange: false)
                page.loadURL(url)
            }
        } else if let tab = store.createComparisonPreview(url, from: source, in: session.space) {
            comparison?.pendingURL = nil
            comparison?.preview = tab.id
            comparison?.focus = source
            refresh(focusPageOnSelectionChange: false)
        }
    }

    @discardableResult
    func focusComparisonPane(_ id: UUID, moveKeyboard: Bool) -> Bool {
        guard let session = currentComparison, id == session.source || id == comparisonDetail else { return false }
        if id != session.focus {
            comparison?.focus = id
            if store.items.isTemporary(id) == false && store.isInSpace(id, session.space) {
                store.selectTab(id, in: session.space, window: windowID)
            }
            refresh(focusPageOnSelectionChange: moveKeyboard)
        }
        return true
    }

    func keepComparisonPreview() {
        guard let session = currentComparison, !session.closing, let id = session.preview,
              let url = store.item(id)?.tab?.url, ContinuousComparison.previewsLink(url, from: "", plainClick: true),
              let group = store.keepComparisonPreview(id, source: session.source, group: session.group,
                                                     in: session.space, fraction: session.sourceFraction) else { return }
        comparison?.pendingURL = nil
        comparison?.keep(in: group)
        comparison?.focus = id
        store.selectTab(id, in: session.space, window: windowID)
        refresh(focusPageOnSelectionChange: false)
    }

    func discardComparisonPreview() {
        guard let id = comparison?.preview else { return }
        comparison?.preview = nil
        comparison?.pendingURL = nil
        browsers.unload(id)
        store.removeComparisonPreview(id)
    }

    /// Explicit source closures wait for every affected comparison before changing the sidebar.
    @discardableResult
    func protectComparisonSources(_ tabs: [UUID], removingSpace: UUID? = nil, then close: @escaping (MainWindowController) -> Void) -> Bool {
        guard let owner = app.mainWindows.first(where: { window in
            guard let session = window.comparison else { return false }
            return session.preview != nil && tabs.contains(session.source)
        }) else { return false }
        owner.finishComparison(removingSpace: removingSpace) { [weak self] in
            guard let self, !self.isTornDown else { return }
            if !self.protectComparisonSources(tabs, removingSpace: removingSpace, then: close) { close(self) }
        }
        return true
    }

    var focusedComparisonPreview: UUID? {
        guard let preview = currentComparison?.preview, browsers.visibleTabID == preview else { return nil }
        return preview
    }

    /// Sync, automation or a late store mutation may remove the source outside the close UI.
    /// Keep its live preview under the original login identity when the space is available.
    func preserveComparisonWithoutSource() {
        guard let session = comparison, store.item(session.source) == nil, !session.closing else { return }
        if session.preview == nil || keepComparisonAside(session) { comparison = nil }
    }

    func preserveComparisonOnForcedWindowClose() {
        guard let session = comparison, let preview = session.preview,
              keepComparisonAside(session, allowLocked: true) else { return }
        comparison = nil
        if let other = app.mainWindows.first(where: { $0 !== self && !$0.isStandalone }),
           let runtime = browsers.release(preview) {
            other.browsers.adopt(runtime)
        }
    }

    @discardableResult
    private func keepComparisonAside(_ session: ContinuousComparison, allowLocked: Bool = false, removingSpace: UUID? = nil) -> Bool {
        guard let preview = session.preview else { return false }
        let profile = browsers.runtime(for: preview).map { $0.browser.profilePath } ?? store.profilePath(item: preview)
        guard store.keepDetachedComparisonPreview(preview, in: session.space, liveProfile: profile, allowLocked: allowLocked,
                                                  removingSpace: removingSpace) else { return false }
        comparison?.preview = nil
        return true
    }

    func finishComparison(putAway: Bool = false, removingSpace: UUID? = nil, then proceed: (() -> Void)? = nil) {
        guard let session = proceed == nil ? currentComparison : comparison, !session.closing,
              !store.isLocked(space: session.space) else { return }
        guard let preview = session.preview else { return leaveComparison(putAway: putAway, then: proceed) }
        comparison?.closing = true
        comparison?.pendingURL = nil
        browsers.canReplaceComparisonPreview(preview) { [weak self] canClose in
            guard let self, self.comparison?.preview == preview else { return }
            guard !self.store.isLocked(space: session.space) else { self.comparison?.closing = false; return }
            if canClose {
                self.closeComparisonPreview(preview, putAway: putAway, then: proceed)
            } else if let window = self.window {
                let dialog = AppDialog(title: L10n.tr("Keep This Preview?"),
                                       message: L10n.tr("Closing the preview can discard changes or end a call."),
                                       actions: [DialogAction(L10n.tr("Keep This Page")), DialogAction(L10n.tr("Close Preview")), .cancel])
                dialog.present(over: window) { [weak self] answer in
                    guard let self, self.comparison?.preview == preview else { return }
                    guard !self.store.isLocked(space: session.space) else { self.comparison?.closing = false; return }
                    if answer == .alertSecondButtonReturn {
                        self.closeComparisonPreview(preview, putAway: putAway, then: proceed)
                    } else {
                        self.comparison?.closing = false
                        if answer == .alertFirstButtonReturn {
                            // The pending close may also remove the source's group.
                            if proceed != nil {
                                guard self.keepComparisonAside(session, removingSpace: removingSpace) else {
                                    self.showToast(L10n.tr("There is no open space for keeping this preview with its current profile."))
                                    return
                                }
                            } else {
                                self.keepComparisonPreview()
                                guard self.comparison?.preview == nil else { return }
                            }
                            self.leaveComparison(putAway: putAway, then: proceed)
                        }
                    }
                }
            } else {
                self.comparison?.closing = false
            }
        }
    }

    private func closeComparisonPreview(_ preview: UUID, putAway: Bool, then proceed: (() -> Void)?) {
        let start = browsers.askBeforeClosing(preview, asked: { [weak self] in
            self?.focusComparisonPane(preview, moveKeyboard: true)
        }) { [weak self] outcome in
            guard let self, self.comparison?.preview == preview else { return }
            self.comparison?.closing = false
            if outcome != .stayed { self.leaveComparison(putAway: putAway, then: proceed) }
        }
        if start == .noPage { leaveComparison(putAway: putAway, then: proceed) }
    }

    func syncComparisonBars(_ session: ContinuousComparison?, detail: UUID?) {
        for card in shell.paneCards {
            guard let session else { card.comparisonBar = nil; continue }
            let id = card.tabID
            let isPreview = id == session.preview
            let other = id == session.source ? detail : session.source
            let bar = card.comparisonBar ?? ComparisonPaneBar()
            var buttons: [ComparisonPaneBar.Action] = []
            if let other {
                buttons.append(.init(title: id == session.source ? L10n.tr("Detail") : L10n.tr("Source"),
                                     icon: id == session.source ? "arrow.right" : "arrow.left") { [weak self] in
                    self?.focusComparisonPane(other, moveKeyboard: true)
                })
            }
            if isPreview {
                buttons.append(.init(title: L10n.tr("Keep This Page"), icon: "bookmark", showsTitle: true) { [weak self] in
                    self?.keepComparisonPreview()
                })
            }
            if session.group != nil {
                buttons.append(.init(title: L10n.tr("Put Away This Group"), icon: "archivebox") { [weak self] in
                    self?.finishComparison(putAway: true)
                })
            }
            buttons.append(.init(title: L10n.tr("End Continuous Preview"), icon: "xmark") { [weak self] in
                self?.finishComparison()
            })
            let title = isPreview ? L10n.tr("Preview")
                : (id == session.source ? L10n.tr("Preview Left Links on the Right") : L10n.tr("Detail"))
            bar.configure(title: title, actions: buttons)
            card.comparisonBar = bar
        }
    }

    func syncElsewhereActions(for card: PaneCardView) {
        let id = card.tabID
        guard card.showsElsewhere, card.videoAway == nil,
              let owner = app.mainWindows.first(where: { $0 !== self && $0.browsers.visibleTabIDs.contains(id) }) else {
            card.elsewhereActions = nil
            return
        }
        let bar = card.elsewhereActions ?? ComparisonPaneBar()
        let editing = owner.browsers.runtime(for: id).map { PageLastClick.edited(in: $0.browser.containerView) } == true
        let title = editing ? L10n.tr("Editing in Another Window") : L10n.tr("Open in Another Window")
        bar.configure(title: title, actions: [
            .init(title: L10n.tr("Go There"), icon: "macwindow.on.rectangle") { [weak owner] in
                owner?.window?.makeKeyAndOrderFront(nil)
                NSApp.activate()
            },
            .init(title: L10n.tr("Take Over Here"), icon: "arrow.down.left") { [weak self, weak owner] in
                guard let self, let owner, let page = owner.browsers.release(id) else { return }
                self.browsers.adopt(page)
                self.window?.makeKeyAndOrderFront(nil)
                NSApp.activate()
                self.refresh()
                owner.refresh(focusPageOnSelectionChange: false)
            },
        ])
        card.elsewhereActions = bar
    }

    private func leaveComparison(putAway: Bool, then proceed: (() -> Void)? = nil) {
        guard let session = comparison else { return }
        discardComparisonPreview()
        comparison = nil
        if let proceed {
            refresh(focusPageOnSelectionChange: false)
            proceed()
            return
        }
        let front = session.latestKept.flatMap { store.item($0) != nil ? $0 : nil } ?? session.source
        store.selectTab(front, in: session.space, window: windowID)
        refresh(focusPageOnSelectionChange: false)
        if putAway, let group = session.group { sidebarActions.putAway([group]) }
    }
}
