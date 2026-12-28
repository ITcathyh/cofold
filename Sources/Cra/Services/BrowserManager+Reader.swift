import AppKit
import CraEngine

/// Reader on the Mac (#1202): the page's side. After each load the page says how much article it has
/// (ReaderArticle.probeScript), so the URL field offers Reader on an article; asked for, it reads the article
/// out (ReaderArticle.script) for the window to show over the page (ReaderOverlayView).
extension BrowserManager {
    /// How long after the load to look again when the page had no article yet: one that builds its text with
    /// scripts (most news sites now) has it by then.
    static let readerSecondLook: TimeInterval = 1.5

    func probeReader(_ id: UUID, _ browser: CraBrowser) {
        guard let rt = runtimes[id], rt.browser === browser, !rt.discarded else { return }
        guard visibleTabIDs.contains(id) else {
            rt.readerProbePending = Self.readerReadable(browser)
            return
        }
        rt.readerProbePending = false
        probeReader(id, revision: rt.navigationRevision, again: true)
    }

    /// One look at the page `revision` loaded; with `again`, another a moment later if it had no article yet.
    private func probeReader(_ id: UUID, revision: UInt, again: Bool) {
        guard let rt = runtimes[id], rt.navigationRevision == revision, !rt.discarded, Self.readerReadable(rt.browser) else { return }
        guard visibleTabIDs.contains(id) else {
            rt.readerProbePending = true
            return
        }
        rt.readerProbePending = false
        rt.browser.evaluate(inIsolatedWorld: PageScript.world, params: Self.readerParams(ReaderArticle.probeScript)) { [weak self] result, _ in
            let score = Self.readerNumber(result)
            DispatchQueue.main.async {
                guard let self, let rt = self.runtimes[id], rt.navigationRevision == revision else { return }
                let wasOffered = ReaderArticle.offersReader(score: rt.readerScore)
                if let score, score > (rt.readerScore ?? -1) { rt.readerScore = score }
                if ReaderArticle.offersReader(score: rt.readerScore) != wasOffered {
                    self.delegate?.browserManagerDidUpdate(id)
                }
                guard again, !ReaderArticle.offersReader(score: rt.readerScore) else { return }
                DispatchQueue.main.asyncAfter(deadline: .now() + Self.readerSecondLook) { [weak self] in
                    self?.probeReader(id, revision: revision, again: false)
                }
            }
        }
    }

    /// The tab's article, read out of its page now; nil when it has none (or no page that can be read).
    func readArticle(_ id: UUID, completion: @escaping (ReaderArticle?) -> Void) {
        guard let rt = runtimes[id], Self.readerReadable(rt.browser) else { return completion(nil) }
        rt.browser.evaluate(inIsolatedWorld: PageScript.world, params: Self.readerParams(ReaderArticle.jsonScript)) { result, _ in
            let article = Self.readerString(result).flatMap(ReaderArticle.init(json:))
            DispatchQueue.main.async { completion(article) }
        }
    }

    func readingScript(_ id: UUID, _ script: String, completion: @escaping (String?) -> Void) {
        guard let rt = runtimes[id], !rt.discarded, Self.readerReadable(rt.browser) else { return completion(nil) }
        let revision = rt.navigationRevision, address = rt.browser.currentURL
        rt.browser.evaluate(inIsolatedWorld: PageScript.world, params: Self.readerParams(script)) { [weak self, weak rt] result, _ in
            let value = Self.readerString(result)
            DispatchQueue.main.async {
                guard let self, let rt, self.runtimes[id] === rt, rt.navigationRevision == revision,
                      rt.browser.currentURL == address else { return completion(nil) }
                completion(value)
            }
        }
    }

    func restoreExcerptWhenLoaded(_ id: UUID, url: String, position: ReadingPosition) {
        runtimes[id]?.readingJump = (url, position)
    }

    func finishReadingJump(_ id: UUID, url: String) {
        guard let rt = runtimes[id], let jump = rt.readingJump else { return }
        rt.readingJump = nil
        guard ReadingPosition.samePage(jump.url, url), !store.isLocked(item: id) else {
            if visibleTabID == id {
                delegate?.browserManagerTranslationToast(id, text: L10n.tr("The excerpt’s source has changed"))
            }
            return
        }
        readingScript(id, jump.position.restoreScript(sameDocument: false, allowProgress: false)) { [weak self] result in
            guard let self, self.visibleTabID == id, result != "quote" else { return }
            let text: String
            if let page = jump.position.page, result == "page" {
                guard jump.position.quote != nil else { return }
                text = L10n.tr("Opened page \(page). The saved selection could not be found.")
            } else if let page = jump.position.page, result != "paragraph" {
                text = L10n.tr("The saved page \(page) could not be found.")
            } else {
                text = L10n.tr("The saved selection could not be found on this page")
            }
            self.delegate?.browserManagerTranslationToast(id, text: text)
        }
    }

    /// The tab's Reader goes, if it was open: its page is another now, or it was closed.
    func leaveReader(_ id: UUID) {
        guard let rt = runtimes[id] else { return }
        rt.readerScore = nil
        rt.readerProbePending = false
        guard let reader = rt.reader as? ReaderOverlayView else { return }
        let address = reader.sourceURL
        reader.readPosition { [weak rt] position in
            if let position, position.hasPosition { rt?.lastReaderPosition = (address, position) }
        }
        rt.reader = nil
        CraLog.note("reader closed: the page changed")
        delegate?.browserManagerDidUpdate(id)
    }

    /// Web pages only: no Cra page, no chrome:// or extension page.
    private static func readerReadable(_ browser: CraBrowser) -> Bool {
        guard !(browser is NativePage), let scheme = URL(string: browser.currentURL)?.scheme?.lowercased() else { return false }
        return ["http", "https", "file"].contains(scheme)
    }

    nonisolated private static func readerParams(_ expression: String) -> String {
        let params: [String: Any] = ["expression": expression, "returnByValue": true]
        return (try? JSONSerialization.data(withJSONObject: params)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
    }

    nonisolated private static func readerValue(_ result: String?) -> Any? {
        guard let data = result?.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any], json["exceptionDetails"] == nil else { return nil }
        return (json["result"] as? [String: Any])?["value"]
    }

    nonisolated private static func readerString(_ result: String?) -> String? { readerValue(result) as? String }
    nonisolated private static func readerNumber(_ result: String?) -> Double? { (readerValue(result) as? NSNumber)?.doubleValue }
}
