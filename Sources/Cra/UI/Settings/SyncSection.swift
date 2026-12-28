import AppKit
import SwiftUI

/// Settings' first tab ▸ Sync: iCloud keeps the sidebar, the settings, the shortcuts and the easels the
/// same on the user's Macs (SettingsSyncService), through the iCloud Documents container, or through CloudKit records
/// (with iCloud Drive on or off) on a Mac whose "Sync through CloudKit" is on (#1670); a folder a provider syncs is the
/// other way.
/// Off, the card is one switch and "Use a folder instead…"; on, the state and Stop Syncing.
/// The same bundle backs Export… and Import… for people with one Mac.
struct SyncSection: View {
    @Environment(SettingsSyncService.self) private var sync
    @State private var importing: (URL, SyncBundleSummary)?
    @State private var notice: String?
    @State private var showsDetails = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }
            .sheet(isPresented: $showsDetails) { CloudSyncDetailsSheet { showsDetails = false }.environment(sync) }
            .sheet(isPresented: Binding(get: { sync.preview != nil }, set: { _ in })) {
                if let preview = sync.preview {
                    SyncReview(sync: sync, preview: preview)
                        .id(preview.id)
                        .interactiveDismissDisabled()
                }
            }
            .alert(L10n.tr("Import these settings?"), isPresented: Binding(get: { importing != nil }, set: { if !$0 { importing = nil } })) {
                Button(L10n.tr("Import")) {
                    if let (url, _) = importing { sync.importBundle(from: url) { notice = $0 ?? L10n.tr("Settings imported.") } }
                }
                Button(L10n.tr("Cancel"), role: .cancel) {}
            } message: {
                if let (_, s) = importing { Text(L10n.tr("\(Self.describe(s)) Importing replaces this Mac’s sidebar, settings and shortcuts, and adds its easels without removing any of this Mac’s.")) }
            }
    }

    @ViewBuilder private var content: some View {
        SettingsHeader("Sync")
        SettingsFeatureCard {
            SettingsPlainRow(SettingsTab.syncSwitch,
                               detail: sync.iCloudAvailable
                                   ? (sync.cloudAvailability ?? .documents).switchDetail
                                   : sync.cloudAvailability?.reason ?? iCloudUnavailableReason,
                               trailing: {
                Toggle(SettingsTab.syncSwitch, isOn: Binding(get: { sync.location == .iCloud }, set: { on in on ? enableICloud() : sync.disable() }))
                    .settingsSwitch().labelsHidden()
                    .disabled(!sync.iCloudAvailable)
            }) {
                // macOS doesn't tell apps which Apple Account is signed in; System Settings shows it.
                Button(L10n.tr("iCloud Settings…")) { NSWorkspace.shared.open(Self.appleAccountSettings) }
            }
            // Per Mac, off by default until CloudKit is the only way (#1670, CloudKitSwitch). Takes effect at once.
            SettingsCardDivider()
            SettingsPlainRow("Sync through CloudKit",
                             detail: "Syncs even with iCloud Drive off.",
                             trailing: {
                Toggle(L10n.tr("Sync through CloudKit"), isOn: Binding(get: { sync.cloudKitSwitch.usesCloudKit }, set: { sync.setThroughCloudKit($0) }))
                    .settingsSwitch().labelsHidden()
                    .disabled(!sync.cloudKitSwitch.canChange)
            }) {
                // Wraps like the detail above it: one line cut "The signed rele…" at the window's width.
                if let note = sync.cloudKitSwitch.note {
                    Text(note).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                }
            }
            if case .folder(let path)? = sync.location {
                SettingsCardDivider()
                SettingsCardRow {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L10n.tr("Sync folder")).font(.system(size: 13))
                        Text((path as NSString).abbreviatingWithTildeInPath)
                            .font(.system(size: 11)).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
                    }
                } trailing: {
                    Button(L10n.tr("Stop Syncing")) { sync.disable() }
                }
            } else if sync.location == nil {
                SettingsCardDivider()
                SettingsCardRow {
                    Text(L10n.tr("Or sync through a folder in Dropbox, OneDrive or a similar service")).font(.system(size: 13))
                } trailing: {
                    Button(L10n.tr("Use a Folder…")) { chooseFolder() }
                }
            }
            if sync.location != nil {
                SettingsCardDivider()
                SettingsCardRow {
                    Text(status).font(.system(size: 13)).foregroundStyle(sync.error == nil ? .secondary : Color.red)
                } trailing: {
                    if !sync.otherDevices.isEmpty {
                        Text(L10n.tr("Also on \(sync.otherDevices.joined(separator: ", "))")).font(.system(size: 13)).foregroundStyle(.secondary)
                    }
                    // CloudKit: what the rounds did, Copy Report and Fetch Everything Again (#1670).
                    if sync.cloud != nil, sync.location == .iCloud {
                        Button(L10n.tr("Details…")) { showsDetails = true }
                    }
                }
                SettingsCardDivider()
                SettingsCardRow {
                    DisclosureGroup(L10n.tr("What will this device receive?")) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(L10n.tr("Macs share spaces, tabs, settings, shortcuts and easels. Website logins stay on each device."))
                            if sync.syncsArchive {
                                Text(L10n.tr("CloudKit also syncs the last 30 days of the archive between supported Macs."))
                                Text(L10n.tr("Records waiting to upload • \(sync.cloudDetails.waiting)"))
                            } else {
                                Text(L10n.tr("The folder has no archive. Your storage provider handles delivery and may still be uploading changes."))
                            }
                            if sync.location == .iCloud {
                                Text(L10n.tr("On iPhone, choose a group in Spaces to open links. Handoff offers only the front web page."))
                            }
                            if let date = sync.lastSync {
                                Text(L10n.tr("Last successful sync • \(date.formatted(date: .abbreviated, time: .standard))"))
                            }
                        }
                        .font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    }
                } trailing: {
                    Button(L10n.tr("Retry")) { sync.retry() }
                }
                ForEach(sync.invitations) { request in
                    SettingsCardDivider()
                    SettingsCardRow {
                        if let group = sync.group(for: request), let page = group.pages.first(where: { $0.id == request.tabID }) {
                            VStack(alignment: .leading) {
                                Text(L10n.tr("From iPhone • \(group.title) • \(page.title)"))
                                Text(L10n.tr("Use this Mac’s current group and layout.")).foregroundStyle(.secondary)
                                Text(page.url).lineLimit(1).truncationMode(.middle)
                            }
                        } else {
                            Text(L10n.tr("The group from iPhone has changed or is unavailable."))
                        }
                    } trailing: {
                        if let group = sync.group(for: request) {
                            Button(L10n.tr("Continue")) {
                                if sync.resume(request, reviewed: group) { NSApp.keyWindow?.performClose(nil) }
                            }
                        }
                        Button(L10n.tr("Dismiss")) { sync.dismiss(request) }
                    }
                }
            }
            SettingsCardDivider()
            SettingsCardRow {
                Text(L10n.tr("Settings file")).font(.system(size: 13))
            } trailing: {
                Button(L10n.tr("Export…")) { exportBundle() }
                    .disabled(sync.transferring)
                Button(L10n.tr("Import…")) { importBundle() }
                    .disabled(sync.transferring)
            }
        }
        SettingsFootnote(notice ?? L10n.tr("Spaces, tabs, settings and shortcuts sync. Logins and history stay on each Mac."))
    }

    static let appleAccountSettings = URL(string: "x-apple.systempreferences:com.apple.systempreferences.AppleIDSettings")!

    /// With iCloud Drive off, it points at Sync through CloudKit when that could turn on.
    private var iCloudUnavailableReason: String {
        sync.cloudKitSwitch.unavailableLine(hasIdentity: FileManager.default.ubiquityIdentityToken != nil)
    }

    private var status: String {
        if let error = sync.error { return error }
        if sync.awaitingDownload { return L10n.tr("Waiting for iCloud to download your other Mac’s sidebar…") }
        if sync.pendingChoice != nil { return L10n.tr("Waiting for your choice") }
        // CloudKit: "Synced" only once every change here is in iCloud (CloudSyncProgress).
        if sync.location == .iCloud, let line = sync.cloudProgress?.line { return line }
        guard let date = sync.lastSync else { return L10n.tr("Not synced yet") }
        return L10n.tr("Synced \(L10n.ago(date))")
    }

    private static func describe(_ s: SyncBundleSummary) -> String {
        let when = s.writtenAt.formatted(Date.FormatStyle(date: .abbreviated, time: .shortened, locale: L10n.dateLocale()))
        return L10n.tr("\(s.device) saved \(L10n.plural("%lld spaces", s.spaces)) and \(L10n.plural("%lld tabs", s.tabs)) on \(when).")
    }

    private func enableICloud() {
        notice = nil
        if case .failed(let reason) = sync.enableICloud() { notice = reason }
    }

    private func folderPanel(prompt: String, message: String) -> NSOpenPanel {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.canCreateDirectories = true
        panel.allowsMultipleSelection = false
        panel.prompt = prompt
        panel.message = message
        return panel
    }

    private func chooseFolder() {
        let panel = folderPanel(prompt: L10n.tr("Sync Here"), message: L10n.tr("Choose a folder your Macs share, in Dropbox, OneDrive or a similar service. Cra keeps its files in a “Cra” folder inside it."))
        guard panel.runModal() == .OK, let url = panel.url else { return }
        notice = nil
        if case .failed(let reason) = sync.enable(folder: url) { notice = reason }
    }

    private func exportBundle() {
        let panel = folderPanel(prompt: L10n.tr("Export"), message: L10n.tr("Choose where to save a “Cra” folder with your sidebar, settings, shortcuts and easels."))
        guard panel.runModal() == .OK, let url = panel.url else { return }
        sync.export(to: url) { notice = $0.map { L10n.tr("Not exported: \($0)") } ?? L10n.tr("Exported to \((url.path as NSString).abbreviatingWithTildeInPath)/Cra.") }
    }

    private func importBundle() {
        let panel = folderPanel(prompt: L10n.tr("Import"), message: L10n.tr("Choose the folder that holds the exported “Cra” folder, or that folder itself."))
        guard panel.runModal() == .OK, let url = panel.url else { return }
        sync.summary(ofBundleIn: url) { summary in
            if let summary { importing = (url, summary) } else { notice = L10n.tr("The folder holds no Cra settings.") }
        }
    }
}


/// No destructive choice is preselected. A changed manifest or local sidebar rebuilds this sheet.
private struct SyncReview: View {
    let sync: SettingsSyncService
    let preview: SettingsSyncService.Preview
    private enum Choice { case review, separate, merge, remote, local }
    @State private var choice: Choice = .review

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L10n.tr("Compare sidebars before syncing")).font(.headline)
            Text(L10n.tr("Saved by \(preview.manifest.device) • \(preview.manifest.writtenAt.formatted(date: .abbreviated, time: .shortened))")).foregroundStyle(.secondary)
            Text(L10n.tr("Locked spaces are hidden here. Sync also includes those spaces. Each Mac keeps its own logins."))
            ScrollView {
                HStack(alignment: .top, spacing: 18) {
                    column(L10n.tr("This Mac"), preview.comparison.local)
                    column(preview.manifest.device, preview.comparison.remote)
                }
            }.frame(height: 165)
            Text(preview.settingsDiffer ? L10n.tr("Settings differ.") : L10n.tr("Settings match."))
            Text(preview.shortcutsDiffer ? L10n.tr("Shortcuts differ.") : L10n.tr("Shortcuts match."))
            Picker(L10n.tr("Action"), selection: $choice) {
                Text(L10n.tr("Review only")).tag(Choice.review)
                if !preview.separate.document.spaces.isEmpty {
                    Text(L10n.tr("Keep a separate local copy without syncing")).tag(Choice.separate)
                }
                Text(L10n.tr("Merge and sync")).tag(Choice.merge)
                Text(L10n.tr("Use That Sidebar")).tag(Choice.remote)
                Text(L10n.tr("Replace It with This Mac’s")).tag(Choice.local)
            }
            Text(effect).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            if let error = sync.error { Text(error).foregroundStyle(.red) }
            HStack {
                Spacer()
                Button(L10n.tr("Cancel")) { sync.disable() }.keyboardShortcut(.cancelAction)
                Button(L10n.tr("Apply")) {
                    switch choice {
                    case .review: break
                    case .separate: sync.useLocal(separate: true)
                    case .merge: sync.useRemote(merge: true)
                    case .remote: sync.useRemote()
                    case .local: sync.useLocal()
                    }
                }.disabled(choice == .review)
            }
        }.padding(20).frame(width: 590)
    }

    private var effect: String {
        switch choice {
        case .review: L10n.tr("No changes until you choose. Cancel leaves both sidebars as they are and turns off this sync setup.")
        case .separate: L10n.tr("Add unlocked web tabs in new profiles on this Mac only. Skip locked spaces, live folders, containers, settings and easels. Sign in again. Skipped items • \(preview.separate.skipped)")
        case .merge: L10n.tr("Sync both sets of spaces. Matching IDs merge, with conflicts and shortcuts taken from the other Mac. Matching names alone stay separate. Default spaces share this Mac’s default login environment.")
        case .remote: L10n.tr("Replace this Mac’s sidebar, settings and shortcuts with the other Mac’s. Add its easels and start syncing.")
        case .local: L10n.tr("Replace the shared sidebar, settings, shortcuts and easels with this Mac’s copies. Other Macs will receive the changes.")
        }
    }

    private func column(_ name: String, _ rows: [SyncComparison.Row]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(name).font(.headline)
            ForEach(rows) { row in
                VStack(alignment: .leading) {
                    Text(L10n.tr("\(row.name) • \(row.profile) • \(L10n.plural("%lld tabs", row.tabs))"))
                    switch row.difference {
                    case .same: Text(L10n.tr("Already present"))
                    case .changed: Text(L10n.tr("Different versions of this space"))
                    case .onlyHere: Text(L10n.tr("Only on this device"))
                    case .sameName: Text(L10n.tr("Same name, separate space"))
                    }
                }.font(.callout)
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}
