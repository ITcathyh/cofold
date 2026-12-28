import AppKit

/// The space, login profile and container a link would use before any page is made.
struct LinkRouteDestination: Equatable {
    let spaceID: UUID
    let littleWindow: Bool
    let profileID: UUID?
    let containerID: UUID?
    let title: String
    let problem: String?

    var available: Bool { problem == nil }

    var description: String {
        if let problem { return L10n.tr("\(title) — \(problem)") }
        return title
    }
}

extension SidebarStore {
    func externalLinkDestination(_ route: LinkDestination) -> LinkDestination {
        // A Little Window rule naming a deleted space uses its automatic destination (#258).
        if case .littleWindow(let id?) = route, space(id) == nil { return .littleWindowInUse }
        return route
    }

    func routeDestination(_ route: LinkDestination, in current: UUID, archived: ArchivedItem? = nil,
                          url: String? = nil) -> LinkRouteDestination {
        let spaceID: UUID
        var remembered: RememberedProfile?
        let address = url ?? archived?.previewURL
        switch route {
        case .mostRecentSpace: spaceID = current
        case .space(let id): spaceID = id
        case .littleWindow(let id?): spaceID = id
        case .littleWindow(nil):
            let lastUsed = focusedSpaceID(window: lastNormalWindowID)
            let sites = prefs.siteProfiles
            remembered = address.flatMap { sites.profile(for: $0) }
            spaceID = address.flatMap { sites.space(for: $0, lastUsed: lastUsed, in: orderedSpaces) } ?? lastUsed
        }
        let littleWindow = route.isLittleWindow
        let space = space(spaceID)
        let profileID = space?.profileID
        let rememberedUnavailable = remembered.map { $0.id != profileID } ?? false
        let unavailableProfile = profileID != nil && profile(profileID) == nil
        let containerID: UUID?
        if littleWindow {
            containerID = nil
        } else if let archived {
            let container = self.container(archived.item.tab?.containerID)
            containerID = SpaceContainerRule.kept(container?.id, spaceProfile: profileID, containerProfile: container?.profileID)
        } else {
            containerID = SpaceContainerRule.defaultContainer(space?.defaultContainerID, spaceProfile: profileID,
                                                             incognito: isIncognito(space: spaceID), in: tabContainers,
                                                             enabled: settings.tabContainersEnabled)
        }
        let profileTitle = unavailableProfile ? L10n.tr("Profile unavailable") : profileName(profileID)
        let location = rememberedUnavailable ? L10n.tr("Remembered profile unavailable")
            : space.map { L10n.tr("\($0.title) · \(profileTitle)") } ?? L10n.tr("Space unavailable")
        let withContainer = container(containerID).map { L10n.tr("\(location) · \($0.name)") } ?? location
        let title = littleWindow ? L10n.tr("Little Window in \(withContainer)") : withContainer
        let problem: String?
        if rememberedUnavailable || space == nil || isStandalone(space: spaceID) {
            problem = L10n.tr("Choose another space")
        } else if unavailableProfile {
            problem = L10n.tr("Choose a space with an available profile")
        } else if isLocked(space: spaceID) {
            problem = L10n.tr("Space is locked")
        } else {
            problem = nil
        }
        return LinkRouteDestination(spaceID: spaceID, littleWindow: littleWindow, profileID: profileID,
                                    containerID: containerID, title: title, problem: problem)
    }

    func originalArchiveDestination(_ entry: ArchivedItem, in current: UUID) -> LinkRouteDestination {
        routeDestination(.space(entry.sourceSpaceID ?? current), in: current, archived: entry)
    }

    func archiveDestination(_ entry: ArchivedItem, in current: UUID, followsRules: Bool = true) -> LinkRouteDestination {
        if followsRules, let url = entry.previewURL, let route = settings.destination(forRestoredURL: url) {
            return routeDestination(route, in: current, archived: entry)
        }
        return originalArchiveDestination(entry, in: current)
    }

    func archiveSourceProfile(_ entry: ArchivedItem) -> String? {
        if let container = self.container(entry.item.tab?.containerID) {
            return CommandBarProfileScope.key(container.profileID)
        }
        return entry.sourceProfile ?? entry.sourceSpaceID.flatMap { sid in
            space(sid).map { CommandBarProfileScope.key($0.profileID) }
        }
    }

    func archiveRouteDisposition(_ entry: ArchivedItem, to target: LinkRouteDestination, in current: UUID) -> ArchiveRouteSafety.Disposition {
        let original = originalArchiveDestination(entry, in: current)
        let sourceProfile = archiveSourceProfile(entry)
        let originalProfile = CommandBarProfileScope.key(original.profileID)
        return ArchiveRouteSafety.disposition(originalAvailable: original.available && (sourceProfile == nil || sourceProfile == originalProfile),
                                               sourceProfile: sourceProfile, targetProfile: CommandBarProfileScope.key(target.profileID),
                                               containerLost: entry.item.tab?.containerID != nil && entry.item.tab?.containerID != target.containerID)
    }

    func archiveRouteSummary(_ id: UUID, in current: UUID, followsRules: Bool = true) -> String? {
        guard let entry = archive.first(where: { $0.id == id }), !isLocked(space: entry.sourceSpaceID) else { return nil }
        let original = originalArchiveDestination(entry, in: current)
        let target = archiveDestination(entry, in: current, followsRules: followsRules)
        let originalTitle: String
        if let source = archiveSourceProfile(entry), source != CommandBarProfileScope.key(original.profileID) {
            let sourceID = UUID(uuidString: source)
            if sourceID == nil || profile(sourceID) != nil {
                let name = profileName(sourceID)
                originalTitle = L10n.tr("\(name) profile")
            } else {
                originalTitle = L10n.tr("Original profile unavailable")
            }
        } else if entry.sourceSpaceID == nil {
            originalTitle = entry.fromLittleWindow == true ? L10n.tr("Little Window") : L10n.tr("Original space unknown")
        } else {
            originalTitle = original.description
        }
        let to = target.description
        if archiveRouteDisposition(entry, to: target, in: current) == .copy {
            return L10n.tr("From \(originalTitle) → Open a copy in \(to)")
        }
        return L10n.tr("From \(originalTitle) → Restore to \(to)")
    }
}

@MainActor
private final class LinkRoutePicker: NSPopUpButton {
    static weak var alert: NSAlert?
    weak var confirmation: NSButton?
    var firstChoice = 0

    @objc func updateConfirmation() {
        confirmation?.isEnabled = indexOfSelectedItem >= firstChoice
    }
}

@MainActor
extension AppDelegate {
    /// A one-time selection is a concrete space/profile/container snapshot. The caller rechecks it before opening.
    func chooseLinkDestination(_ preferred: LinkRouteDestination, in current: UUID, over parent: NSWindow?,
                               archive: ArchivedItem? = nil, requiresChoice: Bool = false, message: String,
                               completion: @escaping @MainActor (LinkRouteDestination) -> Void) {
        let alert = NSAlert()
        alert.messageText = L10n.tr("Choose Where to Open This Time")
        alert.informativeText = message
        let open = alert.addButton(withTitle: L10n.tr("Open"))
        alert.addButton(withTitle: L10n.tr("Cancel"))
        let picker = LinkRoutePicker(frame: NSRect(x: 0, y: 0, width: 320, height: 26), pullsDown: false)
        picker.confirmation = open
        picker.target = picker
        picker.action = #selector(LinkRoutePicker.updateConfirmation)
        picker.setAccessibilityLabel(L10n.tr("Destination"))
        let alternatives = store.orderedSpaces
            .map { store.routeDestination(.space($0.id), in: current, archived: archive) }
            .filter { $0.available && $0 != preferred }
        let choices = (preferred.available ? [preferred] : []) + alternatives
        let offset = requiresChoice || !preferred.available || archive != nil ? 1 : 0
        if offset == 1 { picker.addItem(withTitle: L10n.tr("Choose a destination")) }
        var occurrences: [String: Int] = [:]
        let original = archive.map { store.originalArchiveDestination($0, in: current) }
        for choice in choices {
            let name = choice.title
            let isOriginal = original == choice && archive.map { store.archiveRouteDisposition($0, to: choice, in: current) == .restore } == true
            let title = isOriginal ? L10n.tr("Return to \(name)") : name
            let count = occurrences[title, default: 0] + 1
            occurrences[title] = count
            picker.addItem(withTitle: count == 1 ? title : L10n.tr("\(title) (\(count))"))
        }
        picker.firstChoice = offset
        picker.updateConfirmation()
        alert.accessoryView = picker
        alert.window.initialFirstResponder = picker
        LinkRoutePicker.alert = alert
        let finish: (NSApplication.ModalResponse) -> Void = { response in
            LinkRoutePicker.alert = nil
            let index = picker.indexOfSelectedItem - offset
            guard response == .alertFirstButtonReturn, choices.indices.contains(index) else { return }
            completion(choices[index])
        }
        if let parent = parent ?? AppDialog.parentWindow, parent.isVisible, parent.attachedSheet == nil {
            alert.beginSheetModal(for: parent, completionHandler: finish)
        } else if parent == nil || parent?.isVisible == false {
            finish(alert.runModal())
        }
    }

    /// Exercises the alert's picker and buttons for the isolated routing scenario.
    func debugLinkRouteChoice(_ label: String, choose: Int? = nil, cancel: Bool = false) {
        guard let alert = LinkRoutePicker.alert, let picker = alert.accessoryView as? LinkRoutePicker else {
            CraLog.note("link destination \(label): closed")
            return
        }
        CraLog.note("link destination \(label): \(picker.itemTitles.joined(separator: " | "))")
        if cancel { alert.buttons.last?.performClick(nil) }
        if let choose, picker.itemArray.indices.contains(choose) {
            picker.selectItem(at: choose)
            picker.updateConfirmation()
            alert.buttons.first?.performClick(nil)
        }
    }

    func restoreArchivedLink(_ id: UUID, in current: UUID, over window: NSWindow?,
                             followsRules: Bool = true, chooseOnce: Bool = false,
                             restore: @escaping @MainActor (ArchivedItem, LinkRouteDestination, ArchiveRouteSafety.Disposition) -> Void) {
        guard let entry = store.archive.first(where: { $0.id == id }), !store.isLocked(space: entry.sourceSpaceID) else { return }
        let target = store.archiveDestination(entry, in: current, followsRules: followsRules)
        let disposition = store.archiveRouteDisposition(entry, to: target, in: current)
        let perform: @MainActor (LinkRouteDestination) -> Void = { [weak self] choice in
            guard let self, let latest = store.archive.first(where: { $0.id == id }), latest == entry,
                  !store.isLocked(space: latest.sourceSpaceID),
                  store.routeDestination(choice.littleWindow ? .littleWindow(space: choice.spaceID) : .space(choice.spaceID),
                                         in: current, archived: latest) == choice,
                  choice.available else { return }
            restore(latest, choice, store.archiveRouteDisposition(latest, to: choice, in: current))
        }
        guard chooseOnce || !target.available || disposition == .copy else { return perform(target) }
        var message = store.archiveRouteSummary(id, in: current, followsRules: followsRules) ?? target.description
        if disposition == .copy {
            message += "\n\n" + L10n.tr("Opening in a different login environment keeps the original in the archive.")
        }
        if entry.item.tab?.containerID != nil && entry.item.tab?.containerID != target.containerID {
            message += "\n\n" + L10n.tr("The original container is unavailable at this destination.")
        }
        chooseLinkDestination(target, in: current, over: window, archive: entry, message: message, completion: perform)
    }

    @discardableResult
    func openArchivedLink(_ entry: ArchivedItem, to target: LinkRouteDestination, disposition: ArchiveRouteSafety.Disposition,
                          select: Bool, window: UUID) -> SidebarItem? {
        if target.littleWindow, let url = entry.previewURL {
            openLittleWindow(url: url, space: target.spaceID)
            if disposition == .restore { store.removeFromArchive(entry.id) }
            return nil
        }
        if disposition == .copy {
            guard let url = entry.previewURL else { return nil }
            return store.createTab(url: url, in: target.spaceID, select: select, window: window, container: target.containerID)
        }
        let item = store.restoreArchived(entry.id, select: false, into: target.spaceID)
        if select, let item { store.selectTab(item.id, in: target.spaceID, window: window) }
        return item
    }
}
