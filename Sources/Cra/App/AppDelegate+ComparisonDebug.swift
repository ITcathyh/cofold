import AppKit

extension AppDelegate {
    func comparisonDebug(_ query: [String: String]) -> Bool {
        guard let command = query["comparison"], let main else { return false }
        switch command {
        case "keep":
            main.keepComparisonPreview()
        case "end":
            main.finishComparison()
        case "putAway":
            main.finishComparison(putAway: true)
        case "focusSource":
            if let id = main.currentComparison?.source { main.focusComparisonPane(id, moveKeyboard: false) }
        case "focusDetail":
            if let id = main.comparisonDetail { main.focusComparisonPane(id, moveKeyboard: false) }
        case "history":
            let page = main.comparisonDetail.flatMap { main.browsers.runtime(for: $0)?.browser }
            CraLog.note("comparison history: back=\(page?.canGoBack == true ? 1 : 0) forward=\(page?.canGoForward == true ? 1 : 0)")
        case "click":
            let session = main.currentComparison
            let tab = query["pane"] == "detail" ? main.comparisonDetail : session?.source
            guard let tab, let card = main.shell.card(for: tab), let window = card.window,
                  let x = Double(query["x"] ?? ""), let y = Double(query["y"] ?? "") else { return true }
            let area = card.webArea
            let point = area.convert(NSPoint(x: x, y: area.isFlipped ? y : area.bounds.height - y), to: nil)
            let modifiers = NSEvent.ModifierFlags(rawValue: UInt(query["modifiers"] ?? "") ?? 0)
            TestGesture.click(at: point, in: window, modifiers: modifiers)
        default:
            let session = main.currentComparison
            func name(_ id: UUID?) -> String {
                id.flatMap { store.item($0)?.tab?.url }.flatMap { URL(string: $0)?.query } ?? "-"
            }
            let group = store.tabGroups(in: main.focusedSpaceID).first { item in
                store.tabs(under: item.id).contains { name($0.id) == "n=comparison-source" }
            }
            let members = group.map { store.tabs(under: $0.id).map { name($0.id) }.joined(separator: ",") } ?? "-"
            let tabs = store.allTabs().map { name($0.id) }.filter { $0.hasPrefix("n=comparison-") }.sorted().joined(separator: ",")
            let focus = name(main.browsers.visibleTabID)
            CraLog.note("comparison \(command): source=\(name(session?.source)) preview=\(name(session?.preview)) focus=\(focus) group=\(members) tabs=\(tabs)")
        }
        return true
    }
}
