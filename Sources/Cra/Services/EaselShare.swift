import AppKit
import CraCore
import ImageIO
import UniformTypeIdentifiers

/// Share Easel… and the site's Open in Cra for an easel. Arc kept a shared easel on arc.net; Cra's
/// link carries the easel itself after the # of crabrowser.app/easel#…, pictures shrunk to fit
/// (EaselShareLink), so nothing is stored anywhere. The site's page draws it for anyone, and its
/// Open in Cra button (`cra-easel:`) adds a copy here after asking, as a gallery boost does.
@MainActor
enum EaselShare {
    /// Share Easel… on an easel's sidebar row or its Library card: Arc's warning first (unless it was
    /// turned off), then the link, copied.
    static func share(_ id: UUID, over window: NSWindow?, toast: @escaping (String) -> Void) {
        let easel = EaselFiles.current(id)
        guard !easel.items.isEmpty else {
            toast(L10n.tr("This Easel Is Empty"))
            return
        }
        let hasExcerpts = easel.items.contains {
            if case .link(let link) = $0.kind { return link.excerpt != nil }
            return false
        }
        if hasExcerpts {
            guard let window = window ?? AppDialog.parentWindow, window.attachedSheet == nil else { return }
            previewItems(easel, over: window, toast: toast)
        } else {
            SidebarMenus.confirmShare(over: window, kind: L10n.tr("Easel")) { copyLink(easel, toast: toast) }
        }
    }

    private static func previewItems(_ easel: Easel, over window: NSWindow, toast: @escaping (String) -> Void) {
        let alert = NSAlert()
        alert.messageText = L10n.tr("Choose Items to Share")
        alert.informativeText = L10n.tr("Anyone with the link can see the title “\(easel.title)” and the items you select.")
        alert.addButton(withTitle: L10n.tr("Copy Easel Link"))
        alert.addButton(withTitle: L10n.tr("Cancel"))

        let width: CGFloat = 420
        let scroll = NSScrollView(frame: NSRect(x: 0, y: 0, width: width, height: 225))
        scroll.hasVerticalScroller = true
        let entries = NSStackView()
        entries.orientation = .vertical
        entries.alignment = .leading
        entries.spacing = 12
        var options: [(UUID, NSButton)] = []
        let folder = EaselFiles.picturesFolder(easel.id)
        for item in easel.items {
            let preview = previewContent(item)
            let include = NSButton(checkboxWithTitle: preview.title, target: nil, action: nil)
            include.state = .off
            let row = NSStackView(views: [include])
            row.orientation = .vertical
            row.alignment = .leading
            row.spacing = 4
            let words = [preview.text, item.altText].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: "\n\n")
            if !words.isEmpty {
                let detail = NSTextField(wrappingLabelWithString: words)
                detail.maximumNumberOfLines = 0
                detail.preferredMaxLayoutWidth = width - 24
                detail.widthAnchor.constraint(equalToConstant: width - 24).isActive = true
                row.addArrangedSubview(detail)
            }
            for file in preview.pictures where Easel.isPlainFileName(file) {
                let address = folder.appendingPathComponent(file)
                guard let thumbnail = EaselThumbnail.thumbnail(address, longest: 192) else { continue }
                let picture = NSImageView(image: thumbnail)
                picture.imageScaling = .scaleProportionallyDown
                picture.widthAnchor.constraint(equalToConstant: thumbnail.size.width).isActive = true
                picture.heightAnchor.constraint(equalToConstant: thumbnail.size.height).isActive = true
                row.addArrangedSubview(picture)
            }
            entries.addArrangedSubview(row)
            options.append((item.id, include))
        }
        entries.frame = NSRect(x: 0, y: 0, width: width - 14, height: entries.fittingSize.height)
        scroll.documentView = entries
        scroll.contentView.scroll(to: NSPoint(x: 0, y: max(0, entries.frame.height - scroll.contentSize.height)))
        alert.accessoryView = scroll
        alert.beginSheetModal(for: window) { response in
            guard response == .alertFirstButtonReturn else { return }
            let ids = Set(options.compactMap { $0.1.state == .on ? $0.0 : nil })
            let shared = easel.sharingItems(ids)
            guard !shared.items.isEmpty else { toast(L10n.tr("No Items Selected to Share")); return }
            copyLink(shared, toast: toast)
        }
    }

    private static func previewContent(_ item: Easel.Item) -> (title: String, text: String?, pictures: [String]) {
        switch item.kind {
        case .link(let link):
            if let excerpt = link.excerpt {
                let time = excerpt.captured.formatted(date: .abbreviated, time: .shortened)
                let text = [link.url, time, excerpt.text, excerpt.note].compactMap { $0 }.joined(separator: "\n\n")
                return (L10n.tr("Excerpt from \(link.title ?? link.host)"), text, [])
            }
            let text = [link.url, link.summary].compactMap { $0 }.joined(separator: "\n\n")
            return (link.title ?? link.host, text, [link.image, link.icon].compactMap { $0 })
        case .capture(let capture):
            let title = capture.title ?? Easel.Link(url: capture.url).host
            return (L10n.tr("Screenshot of \(title)"), capture.url, [capture.image])
        case .image(let file): return (L10n.tr("Picture"), nil, [file])
        case .text(let text, _): return (L10n.tr("Text"), text, [])
        case .rectangle: return (L10n.tr("Rectangle"), nil, [])
        case .ellipse: return (L10n.tr("Ellipse"), nil, [])
        case .arrow: return (L10n.tr("Arrow"), nil, [])
        case .freehand: return (L10n.tr("Drawing"), nil, [])
        }
    }

    /// The link for `easel`, made off the main thread (its pictures are shrunk), then copied.
    private static func copyLink(_ easel: Easel, toast: @escaping (String) -> Void) {
        let folder = EaselFiles.pictures(easel.id)
        Task.detached(priority: .userInitiated) {
            let made = EaselShareLink.link(for: easel) { request in
                encode(folder.appendingPathComponent(request.file), side: request.side)
            }
            await MainActor.run {
                guard let made else {
                    CraLog.note("easel share: too big")
                    toast(L10n.tr("This Easel Is Too Big to Share"))
                    return
                }
                // The Mac's clipboard (a scenario's copy has one of its own, CRA_TEST_PASTEBOARD).
                let board = AppDelegate.pasteboard
                board.clearContents()
                board.setString(made.link, forType: .string)
                CraLog.note("easel share: \(easel.items.count) items, \(made.link.count) characters, pictures \(made.fit), \(made.link.prefix(29))")
                switch made.fit {
                case .full, .shrunk: toast(L10n.tr("Copied Easel URL"))
                case .dropped: toast(L10n.tr("Copied Easel URL, Without Its Pictures"))
                }
            }
        }
    }

    /// A picture at most `side` pixels on its longest side: JPEG, or PNG when it has transparency
    /// (a JPEG would paint that black).
    nonisolated static func encode(_ url: URL, side: Int) -> Data? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                                        kCGImageSourceThumbnailMaxPixelSize: side,
                                        kCGImageSourceCreateThumbnailWithTransform: true]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        let alpha = image.alphaInfo
        let opaque = alpha == .none || alpha == .noneSkipFirst || alpha == .noneSkipLast
        let out = NSMutableData()
        let type = (opaque ? UTType.jpeg : UTType.png).identifier as CFString
        guard let destination = CGImageDestinationCreateWithData(out, type, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, image, opaque ? [kCGImageDestinationLossyCompressionQuality: 0.72] as CFDictionary : nil)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return out as Data
    }

    // MARK: Open in Cra

    /// Whether `url` is an easel to add. Then it is dealt with here and must not load or open.
    static func isEaselLink(_ url: String) -> Bool { EaselShareLink.isInstallLink(url) }

    /// Asks over `window` (the page's, or the front browser window) whether to add the easel; yes adds
    /// it to the window's space and opens it.
    static func offer(_ url: String, over window: NSWindow?, from page: String) {
        guard let app = NSApp.delegate as? AppDelegate, let window = window ?? app.main?.window else { return }
        guard window.attachedSheet == nil else {
            CraLog.note("easel link from \(page) while a sheet is up, ignored")
            return
        }
        guard let received = EaselShareLink.easel(from: url) else {
            CraLog.note("easel link from \(page) doesn't read")
            AppDialog(title: L10n.tr("This Easel Link Doesn’t Work"),
                      message: L10n.tr("It may have been cut short when it was copied.")).present(over: window) { _ in }
            return
        }
        let easel = received.easel
        let count = easel.items.count
        CraLog.note("easel link from \(page) offers \(count) items")
        let dialog = AppDialog(title: L10n.tr("Add the “\(easel.title)” Easel?"),
                               message: L10n.plural("It opens as a new Easel in this space, with %lld items. Changes you make stay on this Mac.",
                                                    one: "It opens as a new Easel in this space, with %lld item. Changes you make stay on this Mac.", count),
                               actions: [DialogAction(L10n.tr("Add Easel")), .cancel])
        dialog.present(over: window) { response in
            guard response == .alertFirstButtonReturn else { return }
            guard let added = add(received) else {
                AppDialog(title: L10n.tr("Cra Couldn’t Add This Easel"), message: L10n.tr("The Easel couldn’t be read or saved on this Mac.")).present(over: window) { _ in }
                return
            }
            let controller = app.mainWindows.first { $0.window === window } ?? app.main
            _ = app.store.createTab(url: added.url, title: added.title, select: true, window: controller?.windowID)
            controller?.showToast(L10n.tr("Easel Added"))
            CraLog.note("easel added: \(added.items.count) items")
        }
    }

    /// Writes the easel and the pictures that read as pictures; an item whose picture doesn't is
    /// left out (a link card only loses its picture).
    static func add(_ received: EaselShareLink.Received) -> Easel? {
        var easel = received.easel
        let folder = EaselFiles.pictures(easel.id)
        var written = Set<String>()
        for (name, data) in received.pictures where Easel.isPlainFileName(name) && NSImage(data: data) != nil {
            if (try? data.write(to: folder.appendingPathComponent(name))) != nil { written.insert(name) }
        }
        easel.items = easel.items.compactMap { item in
            var item = item
            switch item.kind {
            case .image(let f): return written.contains(f) ? item : nil
            case .capture(let c): return written.contains(c.image) ? item : nil
            case .link(var l):
                if let i = l.image, !written.contains(i) { l.image = nil }
                if let i = l.icon, !written.contains(i) { l.icon = nil }
                item.kind = .link(l)
                return item
            default: return item
            }
        }
        guard EaselFolder.saveShared(easel, to: EaselFiles.store(easel.id), pictures: folder) else { return nil }
        EaselFiles.listChanged()
        return easel
    }
}
