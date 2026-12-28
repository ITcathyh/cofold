import AppKit
import SwiftUI
import UniformTypeIdentifiers

/// The user sees the exact copy that will be restored, with no browsing or profile changes until Add.
struct SidebarBackupSheet: View {
    @Environment(SidebarStore.self) private var store
    @Environment(SettingsSyncService.self) private var sync
    @Environment(\.dismiss) private var dismiss
    @State private var error: String?

    struct Plan: Identifiable {
        let id = UUID()
        let backup: SidebarBackup
        let source: URL?
        var protectedSpaces: Set<UUID> = []

        @MainActor static func export(_ store: SidebarStore) -> Plan {
            store.waitForSecondaryLoad()
            let document = store.document
            let saved = Dictionary(grouping: store.shownArchive.filter(\.savedForLater), by: \.closeBatchID)
            let folders = saved.values.sorted { ($0.first?.archivedAt ?? .distantPast) > ($1.first?.archivedAt ?? .distantPast) }
                .compactMap { entries -> SidebarBackup.Saved? in
                    guard let first = entries.first, let space = document.spaces.first(where: { $0.id == first.sourceSpaceID }),
                          entries.allSatisfy({ $0.sourceSpaceID == space.id && $0.sourceProfile == CommandBarProfileScope.key(space.profileID) })
                    else { return nil }
                    let groups = entries.compactMap { $0.batch?.layout }.first?.groups ?? []
                    return SidebarBackup.Saved(space: space.id, title: first.batchTitle ?? L10n.tr("Saved for later"),
                                               tabs: entries.map(\.item), groups: groups)
                }
            return Plan(backup: SidebarBackup(document, hiding: store.lockedSpaces, saved: folders), source: nil,
                        protectedSpaces: Set(document.spaces.filter(\.isLockable).map(\.id)))
        }
    }

    let plan: Plan

    var body: some View {
        let doc = plan.backup.document
        VStack(alignment: .leading, spacing: 12) {
            Text(plan.source == nil ? L10n.tr("Export data") : L10n.tr("Preview restored spaces")).font(.headline)
            if let source = plan.source {
                Text(source.lastPathComponent).lineLimit(1).truncationMode(.middle)
                Text(L10n.tr("Add separate spaces in new profiles. Existing tabs and settings stay in place. Sign in again on the restored sites."))
                if sync.location != nil { Text(L10n.tr("The added spaces will also sync to your other devices.")) }
            } else {
                Text(L10n.tr("Markdown lists links, including Today. HTML keeps favorites and pinned links. Both flatten splits."))
                Text(L10n.tr("The Cra backup keeps web tabs, folders, groups, split sizes and focus. Saved groups return as pinned folders."))
                Text(L10n.tr("No private or lock-protected spaces, logins, container settings, live folders, easels or ordinary archive. Review URLs before sharing."))
                Text(L10n.tr("Skipped items in visible spaces • \(plan.backup.skipped)")).foregroundStyle(.secondary)
            }
            Text(L10n.tr("Cra backup • \(L10n.plural("%lld spaces", doc.spaces.count)) • \(L10n.plural("%lld tabs", doc.items.filter(\.isTab).count))"))
                .fontWeight(.medium)
            ScrollView {
                let items = Dictionary(uniqueKeysWithValues: doc.items.map { ($0.id, $0) })
                LazyVStack(alignment: .leading, spacing: 6) {
                    ForEach(doc.spaces) { space in
                        let profile = ProfileNames.name(of: space.profileID, profiles: doc.profiles ?? [], defaultProfileName: nil)
                        DisclosureGroup(L10n.tr("\(space.title) • \(profile)")) {
                            ForEach([space.favoritesContainerID, space.pinnedContainerID, space.todayContainerID], id: \.self) { id in
                                if let root = items[id], !root.children.isEmpty {
                                    Text(section(root)).fontWeight(.medium)
                                    ForEach(root.children, id: \.self) { row in
                                        BackupRow(id: row, items: items)
                                    }
                                }
                            }
                        }
                    }
                }
            }.frame(height: 170)
            if let error { Text(error).foregroundStyle(.red) }
            HStack {
                Button(L10n.tr("Cancel")) { dismiss() }.keyboardShortcut(.cancelAction)
                Spacer()
                if plan.source == nil {
                    Button(L10n.tr("HTML…")) { SidebarExport.run(store, in: NSApp.keyWindow) }
                    Button(L10n.tr("Markdown…")) { SidebarExport.runDataExport(store, in: NSApp.keyWindow) }
                    Button(L10n.tr("Save Cra Backup…")) { save() }.disabled(doc.spaces.isEmpty)
                } else {
                    Button(L10n.tr("Add in New Profiles")) {
                        store.replace(document: plan.backup.adding(to: store.document))
                        dismiss()
                    }
                }
            }
        }.padding(20).frame(width: 540)
        .onChange(of: exportStillVisible) { _, visible in if !visible { dismiss() } }
    }

    private var exportStillVisible: Bool {
        plan.source != nil || store.orderedSpaces.allSatisfy { !$0.isLockable || plan.protectedSpaces.contains($0.id) }
    }

    private func section(_ root: SidebarItem) -> String {
        switch root.container {
        case .favorites: L10n.tr("Favorites")
        case .pinned: L10n.tr("Pinned")
        default: L10n.tr("Today")
        }
    }

    private func save() {
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.json]
        panel.nameFieldStringValue = "Cra Sidebar.json"
        guard panel.runModal() == .OK, let url = panel.url, exportStillVisible else { return }
        do {
            try plan.backup.data().write(to: url, options: .atomic)
            dismiss()
        } catch { self.error = error.localizedDescription }
    }
}

private struct BackupRow: View {
    let id: UUID
    let items: [UUID: SidebarItem]

    var body: some View {
        if let item = items[id] {
            if let tab = item.tab {
                VStack(alignment: .leading) {
                    Text(item.displayTitle)
                    Text(tab.url).font(.caption).textSelection(.enabled)
                    if !tab.savedURL.isEmpty, tab.savedURL != tab.url {
                        Text(L10n.tr("Pinned address • \(tab.savedURL)")).font(.caption)
                    }
                }
            } else {
                DisclosureGroup(item.displayTitle) {
                    ForEach(item.children, id: \.self) { child in BackupRow(id: child, items: items) }
                }
            }
        }
    }
}
