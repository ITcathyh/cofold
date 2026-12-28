import AppKit
import CraEngine
import SwiftUI

extension MainWindowController {
    func reviewTodayTabs(in space: UUID) {
        let service = TidyTabsService.shared
        if store.tidyingSpaces.contains(space) {
            service.cancel(space, store: store)
            return
        }
        guard let window, window.attachedSheet == nil, !store.isLocked(space: space),
              !store.isIncognito(space: space), let container = store.space(space)?.todayContainerID else { return }

        let candidates = Array(store.tidyCandidates(space).prefix(TidyTabs.maximumTabs))
        let urls = Dictionary(uniqueKeysWithValues: candidates.map { ($0.id, $0.tab?.url ?? "") })
        let profile = store.profilePath(space: space)
        let show: TidyTabsService.Review = { [weak self] plan, ids, groupNames in
            self?.showTidyReview(plan, ids: ids, urls: urls, groupNames: groupNames,
                                 space: space, container: container, profile: profile)
        }
        if store.settings.tidyTabs, service.currentModelAvailable,
           service.tidy(space, store: store, review: show) != nil { return }
        let plan = store.manualTidyPlan(candidates, in: space)
        show(plan, candidates.map(\.id), [:])
    }

    private func showTidyReview(_ plan: TidyTabs.Plan, ids: [UUID], urls: [UUID: String],
                                groupNames: [UUID: String], space: UUID, container: UUID, profile: String?) {
        guard let window, window.attachedSheet == nil, store.focusedSpaceID(window: windowID) == space,
              !store.isLocked(space: space), !store.isIncognito(space: space),
              store.profilePath(space: space) == profile, store.space(space)?.todayContainerID == container else { return }
        let groups = Dictionary(uniqueKeysWithValues: store.tabGroups(in: space).map { ($0.id, $0.title ?? "") })
        let validDestinations = Set(groupNames.keys.filter { groups[$0] == groupNames[$0] })
        let available = Set(ids.indices.filter { canTidy(ids[$0], url: urls[ids[$0]], container: container, profile: profile) })
        let offered = TidyTabs.accepted(plan, tabs: available, destinations: validDestinations)
        var targets: [Int: String] = [:]
        for proposal in offered.newGroups {
            for index in proposal.tabs { targets[index] = L10n.tr("Create \(proposal.name)") }
        }
        for (id, members) in offered.joins {
            guard let name = groups[id] else { continue }
            for index in members { targets[index] = L10n.tr("Join \(name)") }
        }

        let rows = ids.enumerated().compactMap { index, id -> TidyReview.Row? in
            guard let item = store.item(id), item.parentID == container else { return nil }
            return .init(id: index, title: item.displayTitle, destination: targets[index])
        }
        let review = TidyReview(rows: rows, selected: Set(targets.keys))
        let sheet = TidyReviewPanel(review: review)
        review.done = { [weak self, weak sheet, weak window] selected in
            guard let sheet, let window else { return }
            window.endSheet(sheet)
            guard let self, let selected, !self.store.isLocked(space: space), !self.store.isIncognito(space: space),
                  self.store.profilePath(space: space) == profile,
                  self.store.space(space)?.todayContainerID == container else { return }
            let now = Dictionary(uniqueKeysWithValues: self.store.tabGroups(in: space).map { ($0.id, $0.title ?? "") })
            let destinations = Set(validDestinations.filter { now[$0] == groupNames[$0] })
            let accepted = Set(selected.filter { ids.indices.contains($0) &&
                self.canTidy(ids[$0], url: urls[ids[$0]], container: container, profile: profile) })
            let current = TidyTabs.accepted(offered, tabs: accepted, destinations: destinations)
            guard current == TidyTabs.accepted(offered, tabs: selected, destinations: validDestinations) else {
                self.showToast(L10n.tr("Today changed. Review the suggestions again."))
                return
            }
            guard !current.isEmpty else { return }
            let undo: UUID? = self.store.applyTidy(current, tabIDs: ids, in: space, preservingUntouched: true)
            self.showToast(L10n.tr("Today tabs organized"), action: .init(title: L10n.tr("Undo"), run: { [weak self] in
                guard let undo, self?.store.undoTidy(matching: undo) == true else { return }
                self?.showToast(L10n.tr("Tab organization undone"))
            }))
        }
        window.beginSheet(sheet)
    }

    func debugTidyReview(_ action: String) {
        guard let sheet = window?.attachedSheet as? TidyReviewPanel else { return }
        let review = sheet.review
        if action == "uncheck-first", let first = review.rows.first(where: { review.selected.contains($0.id) }) {
            review.set(first.id, selected: false)
        } else if action == "apply" { review.done(review.selected) }
        else if action == "cancel" { review.done(nil) }
        CraLog.note("tidy review \(action): proposed=\(review.rows.filter { $0.destination != nil }.count) selected=\(review.selected.count)")
    }

    /// Recheck on Apply: changed URLs, foreground pages, media and agent work stay where they are.
    private func canTidy(_ id: UUID, url: String?, container: UUID, profile: String?) -> Bool {
        guard let item = store.item(id), item.parentID == container, item.tab?.url == url,
              store.profilePath(item: id) == profile, !store.isLocked(item: id),
              !app.mainWindows.contains(where: { $0.selectedTabID == id || $0.browsers.visibleTabIDs.contains(id) }),
              !MCPServer.shared.works(in: id) else { return false }
        guard let runtime = app.runtime(for: id) else { return true }
        let browser = runtime.browser
        return !runtime.isAudible && !browser.isCapturingMedia && !browser.isInPictureInPicture && !browser.isLoading
    }
}

@MainActor @Observable
private final class TidyReview {
    struct Row: Identifiable {
        let id: Int
        let title: String
        let destination: String?
    }

    let rows: [Row]
    var selected: Set<Int>
    var done: (Set<Int>?) -> Void = { _ in }

    init(rows: [Row], selected: Set<Int>) {
        self.rows = rows
        self.selected = selected
    }

    func set(_ id: Int, selected: Bool) {
        if selected { self.selected.insert(id) } else { self.selected.remove(id) }
    }
}

private final class TidyReviewPanel: NSPanel {
    let review: TidyReview

    init(review: TidyReview) {
        self.review = review
        super.init(contentRect: .zero, styleMask: [.titled], backing: .buffered, defer: false)
        contentViewController = NSHostingController(rootView: TidyReviewView(review: review))
    }
}

private struct TidyReviewView: View {
    let review: TidyReview

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L10n.tr("Review Today’s Organization")).font(.headline)
            Text(review.rows.contains { $0.destination != nil }
                 ? L10n.tr("Choose which tabs to move. Unchecked tabs stay where they are.")
                 : L10n.tr("There are no suggestions for these tabs. Select tabs in the sidebar to group them yourself."))
                .foregroundStyle(.secondary)
            ScrollView {
                VStack(alignment: .leading, spacing: 9) {
                    ForEach(review.rows) { row in
                        if let destination = row.destination {
                            Toggle(isOn: Binding(get: { review.selected.contains(row.id) }, set: { review.set(row.id, selected: $0) })) {
                                Text(L10n.tr("\(row.title) · \(destination)"))
                            }
                        } else {
                            Text(L10n.tr("\(row.title) · Keep in place")).foregroundStyle(.secondary)
                        }
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
            }.frame(maxHeight: 300)
            HStack {
                Spacer()
                Button(L10n.tr("Cancel")) { review.done(nil) }.keyboardShortcut(.cancelAction)
                Button(L10n.tr("Apply Selected Moves")) { review.done(review.selected) }
                    .keyboardShortcut(.defaultAction).disabled(review.selected.isEmpty)
            }
        }.padding(20).frame(width: 510)
    }
}
