import Foundation
import Testing
@testable import CraCore

@MainActor
struct ContinuousComparisonTests {
    @Test func onlyPlainNavigableLinksPreview() {
        let source = "https://example.com/catalog?a=1"
        #expect(ContinuousComparison.previewsLink("https://example.com/second", from: source, plainClick: true))
        #expect(!ContinuousComparison.previewsLink("https://example.com/second", from: source, plainClick: false))
        #expect(!ContinuousComparison.previewsLink(source + "#prices", from: source, plainClick: true))
        #expect(!ContinuousComparison.previewsLink("mailto:vendor@example.com", from: source, plainClick: true))
        #expect(!ContinuousComparison.previewsLink("cra://debug", from: source, plainClick: true))
        #expect(ContinuousComparison.previewsLink("https://example.com/catalog?a=2", from: source, plainClick: true))
    }

    @Test func protectsAnInteractedWithOrActivePreview() {
        #expect(ContinuousComparison.canReplace(interacted: false, edited: false, activeMedia: false))
        #expect(!ContinuousComparison.canReplace(interacted: true, edited: false, activeMedia: false))
        #expect(!ContinuousComparison.canReplace(interacted: false, edited: true, activeMedia: false))
        #expect(!ContinuousComparison.canReplace(interacted: false, edited: false, activeMedia: true))
    }

    @Test func previewsAreNotEnumeratedOrSavedAndKeepingPreservesIdentity() throws {
        let table = ItemTable()
        let group = UUID()
        let source = SidebarItem.tab("https://example.com/catalog", title: "Catalog", parent: nil)
        table[source.id] = source
        let preview = SidebarItem.tab("https://example.com/first", title: "", parent: nil)
        table.addTemporary(preview)
        table[preview.id]?.title = "Page title"
        #expect(table[preview.id]?.title == "Page title")
        #expect(table.tabCount == 1)
        #expect(table.changeCount == 1)
        #expect(Array(table.values) == [source])

        var comparison = ContinuousComparison(source: source.id, space: UUID(), sourceFraction: 0.41)
        comparison.preview = preview.id
        var kept = try #require(table[preview.id])
        kept.parentID = group
        table.keepTemporary(kept)
        comparison.keep(in: group)
        #expect(!table.isTemporary(preview.id))
        #expect(table.all[preview.id]?.parentID == group)
        #expect(table.all[preview.id]?.title == "Page title")
        #expect(table.tabCount == 2)
        #expect(comparison.preview == nil)
        #expect(comparison.latestKept == preview.id)
        #expect(comparison.sourceFraction == 0.41)
    }

    @Test func narrowPairRetainsFocusAndRatio() {
        let source = UUID()
        let detail = UUID()
        var comparison = ContinuousComparison(source: source, space: UUID(), sourceFraction: 0.62)
        comparison.preview = detail
        comparison.focus = detail
        #expect(ContinuousComparison.showsOnePane(width: 530))
        #expect(!ContinuousComparison.showsOnePane(width: 740))
        #expect(comparison.focus == detail)
        #expect(comparison.sourceFraction == 0.62)
    }
}
