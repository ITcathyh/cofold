import AppKit

/// The same controls live below the suggestions in the panel and on the home page.
/// Keep the insertion point in the editor while the user checks a destination or reviews removal.
@MainActor
final class CommandBarTools: NSView {
    private weak var bar: CommandBarController?
    private let title = NSTextField.sidebarLabel(size: 12, weight: .semibold)
    private let detail = NSTextField.sidebarLabel(size: 11, weight: .regular)
    private let explanation = NSTextField(wrappingLabelWithString: "")
    private let primary = NSButton()
    private let secondary = NSButton()
    private let cancel = NSButton()
    private var announced = ""

    override init(frame: NSRect) {
        super.init(frame: frame)
        isHidden = true
        detail.textColor = .secondaryLabelColor
        detail.lineBreakMode = .byTruncatingMiddle
        explanation.font = .systemFont(ofSize: Design.TypeSize.tooltip)
        for label in [title, detail, explanation] { addSubview(label) }
        for button in [primary, secondary, cancel] {
            button.bezelStyle = .rounded
            button.controlSize = .small
            button.target = self
            button.action = #selector(press(_:))
            addSubview(button)
        }
    }

    required init?(coder: NSCoder) { fatalError() }
    override var isFlipped: Bool { true }

    func apply(_ c: CommandBarController) {
        bar = c
        isHidden = c.toolsRows == 0
        guard !isHidden else { announced = ""; return }
        let profile = c.store.profileName(c.store.profileID(space: c.barSpace))
        let row = c.selectedRow
        cancel.isHidden = c.review == nil
        explanation.isHidden = c.review == nil
        primary.isHidden = false
        secondary.isHidden = false
        title.usesSingleLineMode = c.review == nil
        title.maximumNumberOfLines = c.review == nil ? 1 : 2
        title.lineBreakMode = c.review == nil ? .byTruncatingTail : .byWordWrapping
        if let review = c.review {
            let archive = review.archiveIDs.count
            title.stringValue = L10n.tr("\(profile) profile · History URLs \(review.historyCount) · Archived tabs \(archive) · Saved pages kept \(review.savedCount)")
            detail.stringValue = review.url
            var lines = [c.feedback, c.confirming
                ? L10n.tr("Delete permanently? Open tabs, pins and saved groups stay.")
                : L10n.tr("Hide on this Mac only. History and archive stay searchable. Deletion keeps open and pinned tabs.")]
            if review.historyCount > 0 { lines.append(L10n.tr("Delete all visits here and shared shortcuts learned for this URL.")) }
            if archive > 0 {
                if c.archiveSyncEnabled() == false { lines.append(L10n.tr("Archive sync is off or unavailable.")) }
                else { lines.append(L10n.tr("Synced Macs may remove these archived tabs after sync.")) }
            }
            if review.hasUnattributedRecords { lines.append(L10n.tr("Older records with no known profile will stay.")) }
            explanation.stringValue = lines.compactMap { $0 }.joined(separator: " ")
            primary.title = L10n.tr("Hide Suggestion  ⌃⇧H")
            primary.isHidden = c.confirming
            secondary.isHidden = !review.canDelete
            if c.confirming { secondary.title = L10n.tr("Delete Permanently  ⌃⇧↩") }
            else if archive == 0 { secondary.title = L10n.tr("Delete History…  ⌃⇧D") }
            else if review.historyCount == 0 { secondary.title = L10n.tr("Delete from Archive…  ⌃⇧D") }
            else { secondary.title = L10n.tr("Delete History and Archive…  ⌃⇧D") }
            cancel.title = L10n.tr("Cancel  ⎋")
        } else {
            let route = row.flatMap(c.routeSummary)
            title.stringValue = c.feedback ?? route ?? c.actionSummary
            if c.store.window().isIncognito { detail.stringValue = L10n.tr("Private window tabs") }
            else if c.expanded { detail.stringValue = L10n.tr("Open tabs in the \(profile) profile · Unlocked spaces only") }
            else if c.scope == .tabs { detail.stringValue = L10n.tr("Tabs in this space · \(profile) profile") }
            else if c.store.settings.commandBarCurrentSpaceOnly || c.store.isStandalone(space: c.barSpace) {
                detail.stringValue = L10n.tr("This space’s tabs · \(profile) history and archive")
            } else {
                detail.stringValue = L10n.tr("Tabs across profiles · \(profile) history and archive")
            }
            if c.undoHidden != nil { primary.title = L10n.tr("Undo Hide  ⌃⇧U") }
            else if route != nil, c.routeOverride != nil { primary.title = L10n.tr("Only This Time…") }
            else {
                primary.title = c.expanded ? L10n.tr("Back  ⎋") : L10n.tr("Other Spaces  ⌃⇧S")
                primary.isHidden = !c.canExpand && !c.expanded
            }
            secondary.title = L10n.tr("Actions  ⌃⇧A")
            secondary.isHidden = !c.canExpand && c.undoHidden == nil && !c.canDelete(row: c.selectedIndex)
                && c.manageableHidden.isEmpty && !c.expanded
        }
        title.toolTip = title.stringValue
        detail.toolTip = detail.stringValue
        let message = [title.stringValue, detail.stringValue, explanation.isHidden ? "" : explanation.stringValue].joined(separator: " ")
        if message != announced, let window, c.isOpen {
            announced = message
            NSAccessibility.post(element: window, notification: .announcementRequested,
                                 userInfo: [.announcement: message, .priority: NSAccessibilityPriorityLevel.low.rawValue])
        }
        needsLayout = true
    }

    override func layout() {
        super.layout()
        var right = bounds.width - 12
        let review = bar?.review != nil
        let visible = [cancel, secondary, primary].filter { !$0.isHidden }
        var y = bounds.height - (review ? 29 : 36)
        for b in visible {
            let w = min(ceil(b.intrinsicContentSize.width), bounds.width - 24)
            if review, right - w < 8 { right = bounds.width - 12; y -= 26 }
            b.frame = NSRect(x: right - w, y: y, width: w, height: 24)
            right = b.frame.minX - 5
        }
        let width = max(0, (review ? bounds.width - 12 : right) - 16)
        let extra: CGFloat = review && title.intrinsicContentSize.width > width ? 16 : 0
        title.frame = NSRect(x: 16, y: 5, width: width, height: 17 + extra)
        detail.frame = NSRect(x: 16, y: 23 + extra, width: width, height: 17)
        explanation.frame = NSRect(x: 16, y: 45 + extra, width: width, height: max(0, y - 49 - extra))
    }

    func debugPressReview(cancelled: Bool) {
        guard bar?.review != nil, !isHidden else { return }
        let button = cancelled ? cancel : secondary
        if !button.isHidden { button.performClick(nil) }
    }

    @objc private func press(_ button: NSButton) {
        guard let c = bar, c.isOpen else { return }
        if c.confirming, NSApp.currentEvent?.type == .leftMouseUp, (NSApp.currentEvent?.clickCount ?? 0) > 1 { return }
        if button === cancel { c.dismissReview() }
        else if c.review != nil {
            if button === secondary { c.requestRemoval() } else { c.hideSuggestion() }
        } else if button === secondary { actions(c) }
        else if let url = c.undoHidden { c.unhide(url, profile: c.store.profileID(space: c.barSpace)) }
        else if let row = c.selectedRow, c.routeSummary(row) != nil, let override = c.routeOverride { override(row) }
        else { c.toggleExpanded() }
    }

    private func actions(_ c: CommandBarController) {
        let menu = NSMenu()
        if c.canExpand || c.expanded {
            menu.addItem(BlockMenuItem(title: c.expanded ? L10n.tr("Back to Previous Results") : L10n.tr("Search Tabs in This Profile")) { c.toggleExpanded() })
        }
        let profile = c.store.profileID(space: c.barSpace)
        if let row = c.selectedRow {
            if let id = row.tabID, c.onOpenCopy != nil, c.store.commandBarCopySource(id, in: c.barSpace) != nil {
                menu.addItem(BlockMenuItem(title: L10n.tr("Open a Copy in This Space")) { c.openCopy(row) })
            }
            if let change = c.routeOverride, c.routeSummary(row) != nil {
                menu.addItem(BlockMenuItem(title: L10n.tr("Only This Time…")) { change(row) })
            }
            if case .archived(let id) = row.kind, c.onRestoreGroup != nil,
               c.store.shownArchive.contains(where: { $0.id == id && $0.savedForLater }) {
                menu.addItem(BlockMenuItem(title: L10n.tr("Restore Saved Group")) { c.restoreSavedGroup(id) })
            }
            if c.canExpand, row.kind == .history, let url = row.url, c.window == .browser, c.mode == .newTab {
                let tabs = c.engine.suggestions(for: "", inTabsOf: c.barSpace, currentTabID: c.store.selectedTabID, sameProfile: true, exactURL: url)
                for tab in tabs.items {
                    guard let sid = tab.spaceID, let space = c.store.space(sid), let id = tab.tabID else { continue }
                    menu.addItem(BlockMenuItem(title: L10n.tr("Return to \(space.title) · \(tab.title)")) {
                        guard c.store.profileID(space: c.barSpace) == profile, c.store.profileID(space: sid) == profile,
                              !c.store.isLocked(space: sid), c.store.isInSpace(id, sid), c.store.item(id)?.tab?.url == url else { return }
                        c.commit(tab)
                    })
                }
            }
            if c.canDelete(row: c.selectedIndex) {
                menu.addItem(BlockMenuItem(title: L10n.tr("Hide or Delete Suggestion…")) {
                    if let i = c.result.items.firstIndex(where: { $0.id == row.id }) { c.reviewSuggestion(row: i) }
                })
            }
        }
        let hidden = c.manageableHidden
        if !hidden.isEmpty {
            let manage = NSMenuItem(title: L10n.tr("Manage Hidden Suggestions"), action: nil, keyEquivalent: "")
            let list = NSMenu()
            for url in hidden.sorted() {
                list.addItem(BlockMenuItem(title: L10n.tr("Show \(url)")) { c.unhide(url, profile: profile) })
            }
            manage.submenu = list
            menu.addItem(manage)
        }
        menu.popUp(positioning: nil, at: NSPoint(x: secondary.frame.minX, y: secondary.frame.maxY), in: self)
    }

    func takesKey(_ event: NSEvent, editor: NSTextView?) -> Bool {
        guard event.type == .keyDown, let c = bar, c.isOpen, editor?.hasMarkedText() != true else { return false }
        if SuggestionDeletion.isShortcut(keyCode: event.keyCode, modifiers: event.modifierFlags.rawValue) {
            if c.review == nil { c.reviewSuggestion(row: c.selectedIndex) }
            return true
        }
        if c.review != nil, event.keyCode == 53 { c.dismissReview(); return true }
        guard !isHidden, event.modifierFlags.intersection([.shift, .control, .option, .command]) == [.control, .shift],
              !event.isARepeat else { return false }
        if c.review != nil {
            switch event.keyCode {
            case 4 where !c.confirming: c.hideSuggestion()
            case 2 where !c.confirming: c.requestRemoval()
            case 36 where c.confirming: c.requestRemoval()
            default: return false
            }
        } else {
            switch event.keyCode {
            case 0 where !secondary.isHidden: actions(c)
            case 1 where c.canExpand || c.expanded: c.toggleExpanded()
            case 32 where c.undoHidden != nil: press(primary)
            default: return false
            }
        }
        return true
    }
}

extension CommandBarController {
    var manageableHidden: Set<String> {
        guard !store.window().isIncognito, !store.isLocked(space: barSpace) else { return [] }
        let hidden = store.ranking.hiddenURLs(on: store.profileID(space: barSpace))
        guard !hidden.isEmpty, !store.lockedSpaces.isEmpty else { return hidden }
        return hidden.subtracting(store.archive.compactMap { store.isLocked(archived: $0) ? $0.item.tab?.url : nil })
    }

    var actionSummary: String {
        guard let row = selectedRow else { return L10n.tr("No matching tabs") }
        let sid = row.spaceID ?? barSpace
        let place = store.space(sid)?.title ?? ""
        let profile = store.profileName(store.profileID(space: sid))
        let current = store.selectedTabID
        if let tab = row.tabID {
            let empty = current.flatMap { store.item($0)?.isEmptyTab == true ? $0 : nil }
            let sameProfile = empty.map { store.profileDirectoryName(item: $0) == store.profileDirectoryName(item: tab) } ?? false
            switch SplitPanePick.of(picked: tab, emptyPane: empty, panes: empty.map { store.paneTabIDs(for: $0) } ?? [], sameProfile: sameProfile) {
            case .join: return L10n.tr("Move into this pane · \(place) · \(profile) profile")
            case .selectPane: return L10n.tr("Focus existing pane · \(place) · \(profile) profile")
            case .switchTo:
                if let other = otherWindow(tab), let index = store.prefs.windows.firstIndex(where: { $0.id == other.windowID }) {
                    return L10n.tr("Go to window \(index + 1) · \(place) · \(profile) profile")
                }
                return L10n.tr("Switch to tab · \(place) · \(profile) profile")
            }
        }
        if !row.isPage && row.kind != .search { return row.title }
        if window == .littleWindow { return L10n.tr("Open in this Little Window · \(profile) profile") }
        if case .archived = row.kind { return L10n.tr("Restore · \(place) · \(profile) profile") }
        if let current, let tab = store.item(current) {
            if tab.isEmptyTab { return L10n.tr("Open in this pane · \(profile) profile") }
            if mode == .editURL {
                if let url = row.url, store.isPinned(current), PinnedNavigation.typedURLOpensNewTab(url, from: tab.tab?.url ?? "") {
                    return L10n.tr("Open a Today tab · \(place) · \(profile) profile")
                }
                if let split = store.splitContaining(current), let index = split.children.firstIndex(of: current) {
                    return L10n.tr("Open in pane \(index + 1) · \(place) · \(profile) profile")
                }
                return L10n.tr("Open in this tab · \(place) · \(profile) profile")
            }
        }
        return L10n.tr("Open a new tab · \(place) · \(profile) profile")
    }
}
