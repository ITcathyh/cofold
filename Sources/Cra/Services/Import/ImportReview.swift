import Foundation

/// A local source identifier and its destination, never a URL, title, or credential.
/// A renamed destination still matches. A space moved to another profile no longer does.
struct ImportOrigin: Codable {
    let browser: String
    let folder: String
    let sourceID: String
    let spaceID: UUID
    let profileID: UUID?

    static var file: JSONStore<[ImportOrigin]> { JSONStore("imported-spaces.json") }
}

extension ImportedItem {
    var pages: [ImportedItem] { isFolder ? children.flatMap(\.pages) : [self] }
}

struct ImportDestination {
    var title: String
    var profileName: String
    var profileID: UUID?
    var newProfile: Bool
    var target: Space?
    var collisions: [Space]
    var incoming: ImportedSpace
    var existing: [ImportedItem] = []
    var linksOnly: Bool { incoming.mergeInto != nil }
}

extension SidebarStore {
    func importTargets(named name: String) -> [Space] {
        orderedSpaces.filter {
            !isStandalone(space: $0.id) && !isLocked(space: $0.id)
                && $0.defaultContainerID == nil && $0.title.caseInsensitiveCompare(name) == .orderedSame
        }
    }

    /// The picker and the writer use the same resolution. A stale explicit target
    /// (deleted, renamed, locked, or switched profile) invalidates the selection.
    func importDestinations(_ plan: ImportPlan, replacing: [UUID] = []) -> [ImportDestination]? {
        let origins = ImportOrigin.file.load { [] }.filter { origin in
            guard let s = space(origin.spaceID) else { return false }
            return origin.browser == plan.source && s.profileID == origin.profileID
                && !isLocked(space: s.id) && !isStandalone(space: s.id) && s.defaultContainerID == nil
        }
        var titles = Set(orderedSpaces.filter { !replacing.contains($0.id) }.map { $0.title.lowercased() })
        var names = Set(profiles.map { $0.name.lowercased() } + [profileName(nil).lowercased()])
        func unique(_ name: String, taken: inout Set<String>) -> String {
            let base = Space.limitedTitle(name)
            if taken.insert(base.lowercased()).inserted { return base }
            var n = 1
            while true {
                func imported(_ title: String) -> String {
                    n == 1 ? L10n.tr("\(title) (Imported)") : L10n.tr("\(title) (Imported \(n))")
                }
                let room = max(0, Space.maximumTitleLength - imported("").count)
                let candidate = imported(String(base.prefix(room)))
                if taken.insert(candidate.lowercased()).inserted { return candidate }
                n += 1
            }
        }
        let conflicts = Set(plan.spaces.filter { titles.contains($0.title.lowercased()) }.map(\.historySource))
        var addedProfiles: [String: String] = [:]
        var rows: [ImportDestination] = []
        var seen: [UUID: Set<String>] = [:]
        for sp in plan.spaces {
            let matches = importTargets(named: sp.title)
            let prior = origins.filter { $0.folder == sp.historySource }
            let previous = prior.first { $0.sourceID == sp.sourceID }.flatMap { space($0.spaceID) }
            if let target = sp.mergeInto, !matches.contains(target) { return nil }
            let destination = sp.mergeInto ?? previous
            let title = destination?.title ?? unique(sp.title, taken: &titles)
            let profileID = destination == nil ? prior.first?.profileID : destination?.profileID
            let namedChrome = sp.sourceProfileName != nil && sp.historySource != "Default" && plan.spaces.count > 1
            let separate = sp.profile != nil || (sp.sourceID != nil && (plan.isolateProfiles || conflicts.contains(sp.historySource) || namedChrome))
            let makeProfile = destination == nil && prior.isEmpty && separate
            let name: String
            if let target = destination {
                name = profileName(target.profileID)
            } else if makeProfile {
                let key = sp.historySource
                if addedProfiles[key] == nil { addedProfiles[key] = unique(sp.profile?.name ?? sp.sourceProfileName ?? plan.source, taken: &names) }
                name = addedProfiles[key]!
            } else {
                name = profileName(profileID)
            }
            var row = ImportDestination(title: title, profileName: name, profileID: profileID, newProfile: makeProfile,
                                        target: destination, collisions: matches, incoming: sp)
            if let target = destination {
                if seen[target.id] == nil {
                    let lists = [target.favoritesContainerID, target.pinnedContainerID, target.todayContainerID]
                    seen[target.id] = Set(lists.flatMap { tabs(under: $0) }.compactMap(\.tab).flatMap { [$0.url, $0.savedURL] })
                }
                // A links-only merge never writes to profile-wide Favorites, starts
                // a live folder, creates a split or brings across an active page.
                func fresh(_ list: [ImportedItem]) -> [ImportedItem] {
                    var out: [ImportedItem] = []
                    for var item in list {
                        if item.isFolder {
                            item.children = fresh(item.children)
                            if !item.children.isEmpty { out.append(item) }
                        } else if let url = item.url {
                            if row.linksOnly && !["https", "http"].contains(URL(string: url)?.scheme?.lowercased() ?? "") {
                                row.incoming.skipped.append(ImportSkip(title: item.customTitle ?? item.pageTitle, url: url, reason: .notAWebPage))
                            } else if seen[target.id]!.insert(url).inserted {
                                if row.linksOnly { item.currentURL = nil; item.liveItemURL = nil }
                                out.append(item)
                            } else {
                                row.existing.append(item)
                            }
                        }
                    }
                    return out
                }
                if row.linksOnly {
                    row.incoming.favorites = []
                    row.incoming.pinned = fresh((sp.favorites + sp.pinned).flatMap(\.pages))
                    row.incoming.today = fresh(sp.today.flatMap(\.pages))
                } else {
                    row.incoming.favorites = fresh(sp.favorites)
                    row.incoming.pinned = fresh(sp.pinned)
                    row.incoming.today = fresh(sp.today)
                }
            }
            rows.append(row)
        }
        return rows
    }

    /// Leaves changed pages (including a split with an edited pane), closed pages,
    /// shared profile data and other categories alone. No archival side effects.
    func undoImport(_ receipt: SidebarImportUndo) -> [String] {
        var protected = Set(prefs.windows.flatMap { $0.selectedTabPerSpace.values })
        for id in receipt.items.keys where isLocked(item: id) { protected.insert(id) }
        let remove = receipt.removable(in: items.all, protecting: protected)
        let parents = Set(remove.compactMap { items[$0]?.parentID }).subtracting(remove)
        for id in parents { items[id]?.children.removeAll(where: remove.contains) }
        for id in remove { items[id] = nil; forgetClosedPinnedTab(id) }
        var kept: [String] = []
        for old in receipt.spaces {
            guard let s = space(old.id), !isLocked(space: s.id) else { continue }
            let lists = [s.favoritesContainerID, s.pinnedContainerID, s.todayContainerID]
            if s == old && lists.allSatisfy({ items[$0]?.children.isEmpty == true }) && spaceOrder.count > 1 {
                deleteSpace(s.id)
            } else {
                kept.append(s.title)
            }
        }
        for id in receipt.items.keys where !isLocked(item: id) {
            if let item = items[id] { kept.append(item.title ?? item.tab?.savedTitle ?? item.tab?.url ?? L10n.tr("Split View")) }
        }
        touchAfterImport()
        return kept.sorted()
    }
}
