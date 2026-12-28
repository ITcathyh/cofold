import Foundation
import Testing
@testable import CraCore

struct TidyTabsReviewTests {
    @Test func previewAppliesOnlyAcceptedTabsAndStillValidDestinations() {
        let keep = UUID(), removed = UUID()
        let plan = TidyTabs.Plan(newGroups: [.init(name: "Quotes", tabs: [0, 1]), .init(name: "Travel", tabs: [2])],
                                 joins: [keep: [3, 4], removed: [5]])
        let result = TidyTabs.accepted(plan, tabs: [1, 3, 5], destinations: [keep])
        #expect(result == .init(newGroups: [.init(name: "Quotes", tabs: [1])], joins: [keep: [3]]))
        #expect(TidyTabs.accepted(plan, tabs: [], destinations: [keep]).isEmpty)
    }

    @Test func manualGroupingPrefersSourcesThenHostAndLeavesSingles() {
        let ids = (0..<5).map { _ in UUID() }
        let source = UUID()
        let tabs = zip(ids, ["one.test", "two.test", "one.test", "one.test", "solo.test"]).map {
            TidyTabs.Tab(id: $0.0, title: "", host: $0.1)
        }
        let plan = TidyTabs.bySource(tabs, referrers: [ids[0]: (source, "Directory"), ids[1]: (source, "Directory")])
        #expect(plan == .init(newGroups: [.init(name: "Directory", tabs: [0, 1]),
                                        .init(name: "one.test", tabs: [2, 3])], joins: [:]))
    }
}
