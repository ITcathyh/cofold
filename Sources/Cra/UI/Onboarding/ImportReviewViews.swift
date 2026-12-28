import SwiftUI

/// Expandable local details, also used for files whose page count is unknown.
struct ImportDetails: View {
    let title: String
    let entries: [String]
    @State private var showing = false

    var body: some View {
        Button { showing = true } label: {
            HStack(spacing: 4) {
                Text(title)
                Text(String(entries.count)).monospacedDigit()
                Image(systemName: "chevron.right").font(.system(size: Design.TypeSize.badge))
            }
        }
        .buttonStyle(.link)
        .disabled(entries.isEmpty)
        .popover(isPresented: $showing) {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 10) {
                    ForEach(entries.indices, id: \.self) { i in
                        Text(entries[i]).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
                    }
                }.padding()
            }.frame(width: 360, height: 260)
        }
    }
}

struct ImportSpaceChoice: View {
    let model: ImportFlowModel
    let index: Int
    let source: ImportedSpace
    let destination: ImportDestination
    let c: ImportColors

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            if !destination.collisions.isEmpty {
                Picker(L10n.tr("Destination"), selection: Binding(
                    get: { destination.incoming.mergeInto?.id },
                    set: { id in model.chooseTarget(destination.collisions.first { $0.id == id }, for: index) }
                )) {
                    Text(L10n.tr("Keep separate")).tag(nil as UUID?)
                    ForEach(destination.collisions) { space in
                        Text(L10n.tr("Merge links only into \(space.title) · \(model.profileName(space))"))
                            .tag(Optional(space.id))
                    }
                }.labelsHidden().frame(maxWidth: .infinity)
                ForEach(destination.collisions) { space in
                    Text(L10n.tr("In Cra · \(space.title) · \(model.profileName(space)) · \(model.pageCount(space)) pages"))
                }
            }
            Text(L10n.tr("→ \(destination.title) · Profile: \(destination.profileName)")).fontWeight(.medium)
            if destination.target != nil {
                let added = destination.incoming.itemCount + destination.incoming.favorites.flatMap(\.pages).count
                HStack {
                    Text(L10n.tr("New links: \(added)"))
                    ImportDetails(title: L10n.tr("Already here"), entries: destination.existing.compactMap(\.url))
                }
            }
            if !source.pinned.isEmpty {
                ImportDetails(title: L10n.tr("Pinned addresses"), entries: source.pinned.flatMap(\.pages).compactMap { item in
                    guard let home = item.url else { return nil }
                    if let current = item.currentURL { return L10n.tr("Pinned: \(home)\nCurrent: \(current)") }
                    return home
                })
            }
        }
        .font(.system(size: Design.TypeSize.tooltip)).foregroundStyle(c.body)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16).padding(.bottom, 6)
        .onHover { if $0 { model.previewSpace = index } }
    }
}

struct ImportOutcomeDetails: View {
    let model: ImportFlowModel
    let result: SidebarStore.ImportResult

    var body: some View {
        let skipped = ImportKind.allCases.flatMap { result.report[$0].skipped }
        VStack(alignment: .leading, spacing: 7) {
            HStack(spacing: 12) {
                ImportDetails(title: L10n.tr("Added"), entries: result.added)
                ImportDetails(title: L10n.tr("Already here"), entries: result.existing)
            }
            HStack(spacing: 12) {
                ImportDetails(title: L10n.tr("Skipped"), entries: skipped.filter { $0.reason != .unreadable }.map { "\($0.title)\n\($0.url)\n\($0.reason.text)" })
                ImportDetails(title: L10n.tr("Unreadable files"), entries: skipped.filter { $0.reason == .unreadable }.map { "\($0.title)\n\($0.url)" })
            }
            if let kept = model.keptAfterUndo {
                Text(L10n.tr("Unchanged sidebar additions removed."))
                ImportDetails(title: L10n.tr("Kept"), entries: kept)
            } else {
                Text(L10n.tr("Check a pin and a split. Open a site to verify sign-in, even if its cookies were copied."))
                if result.undo != nil {
                    UndoImportButton(model: model)
                }
            }
        }
    }
}

struct UndoImportButton: View {
    let model: ImportFlowModel
    @State private var confirm = false

    var body: some View {
        Button(L10n.tr("Undo last sidebar import…")) { confirm = true }
            .buttonStyle(.link)
            .alert(L10n.tr("Remove unchanged sidebar additions?"), isPresented: $confirm) {
                Button(L10n.tr("Undo Sidebar Import"), role: .destructive) { model.undoSidebarImport() }
                Button(L10n.tr("Cancel"), role: .cancel) {}
            } message: {
                Text(L10n.tr("Edited and existing items stay. This cannot undo browsing, sync or sign-ins. Manage profiles, passwords and settings in Settings, extensions in Extensions, and history and archived tabs in Library."))
            }
    }
}
