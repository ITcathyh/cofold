import AppKit
import UniformTypeIdentifiers

/// A download row's context menu, in the tray over the Library button and on Library ▸ Downloads
/// alike (#272). Which items show is CraCore's `DownloadMenu`; this performs them.
@MainActor
enum DownloadRowMenu {
    static func fill(_ menu: NSMenu, for row: DownloadHistory.Listed, over window: NSWindow? = nil) {
        let history = DownloadHistory.shared
        let url = URL(fileURLWithPath: row.path)
        let fileKind = kind(of: row.name)
        let source: String?
        let sections: [[DownloadMenu.Action]]
        switch row {
        case .finished(let entry):
            source = history.whereFroms(for: entry.path).first { TroubleshootingSite($0) != nil }
            sections = DownloadMenu.sections(for: row, hasSource: source != nil,
                                             canLocate: window != nil && history.entries.contains { $0.id == entry.id },
                                             fileExists: FileManager.default.fileExists(atPath:))
        case .live(let live):
            source = TroubleshootingSite(live.url) == nil ? nil : live.url
            sections = DownloadMenu.sections(for: row, hasSource: source != nil, canPause: history.canPause(live),
                                             canCancel: history.canCancel(live), canRedownload: history.canRedownload(live),
                                             fileExists: FileManager.default.fileExists(atPath:))
        }
        for (i, section) in sections.enumerated() {
            if i > 0 { menu.addItem(.separator()) }
            for action in section {
                MenuItems.add(menu, DownloadMenu.title(action, kind: fileKind, fileName: row.name)) { [weak window] in
                    switch (action, row) {
                    case (.open, _): NSWorkspace.shared.open(url)
                    case (.copy, _): FileCopy.put(url, on: AppDelegate.pasteboard)
                    case (.showInFinder, _): NSWorkspace.shared.activateFileViewerSelecting([url])
                    case (.copySource, _):
                        if let source { CopyURL.put(source, on: AppDelegate.pasteboard) }
                    case (.locate, .finished(let entry)):
                        if let window { history.locate(entry, over: window) }
                    case (.pause, .live), (.resume, .live), (.redownload, .live):
                        perform(action, on: row, over: window)
                    case (.cancel, .live(let live)): history.control(live.id, .cancel)
                    case (.hide, _): history.hide(row)
                    case (.moveToTrash, .finished(let entry)): history.moveToTrash(entry)
                    default: break
                    }
                }
            }
        }
    }

    static func primaryAction(for row: DownloadHistory.Listed) -> DownloadMenu.Action? {
        guard case .live(let live) = row else { return nil }
        let history = DownloadHistory.shared
        return DownloadMenu.primaryAction(for: row, canPause: history.canPause(live), canRedownload: history.canRedownload(live))
    }

    static func perform(_ action: DownloadMenu.Action, on row: DownloadHistory.Listed, over window: NSWindow?) {
        guard case .live(let live) = row else { return }
        switch action {
        case .pause: DownloadHistory.shared.control(live.id, .pause)
        case .resume: DownloadHistory.shared.control(live.id, .resume)
        case .redownload:
            DownloadHistory.shared.redownload(live) { [weak window] in
                guard let window else { return }
                AppDialog(title: L10n.tr("Couldn’t Restart the Download"),
                          message: L10n.tr("Open the original page and try its download link again.")).present(over: window) { _ in }
            }
        default: break
        }
    }

    /// Library ▸ Downloads' line under a finished file: its kind and the site it came from (#898).
    static func libraryDetail(for e: DownloadHistory.Entry) -> String {
        DownloadRow.libraryDetail(kind: kind(of: e.name), whereFroms: DownloadHistory.shared.whereFroms(for: e.path))
    }

    /// The kind Arc names a file by, from its extension's type.
    static func kind(of name: String) -> DownloadMenu.Kind? {
        guard let type = UTType(filenameExtension: (name as NSString).pathExtension) else { return nil }
        return DownloadMenu.Kind.first { k in
            let t: UTType = switch k {
            case .image: .image
            case .diskImage: .diskImage
            case .pdf: .pdf
            case .movie: .movie
            case .audio: .audio
            case .zip: .zip
            case .archive: .archive
            }
            return type.conforms(to: t)
        }
    }
}
