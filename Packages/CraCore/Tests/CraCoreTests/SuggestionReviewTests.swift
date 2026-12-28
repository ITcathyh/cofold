import CraCore
import Foundation
import Testing

struct SuggestionReviewTests {
    let url = "https://example.test/doc?q=1#note"

    @Test func exactScopeIncludesIDsAndLeavesSavedCopies() {
        let sid = UUID(), work = UUID()
        func entry(_ page: String, profile: UUID? = nil) -> ArchivedItem {
            ArchivedItem(archivedAt: Date(), reason: .manual, sourceSpaceID: sid, wasPinned: false, item: .tab(page, parent: nil),
                         sourceProfile: CommandBarProfileScope.key(profile))
        }
        let one = entry(url), two = entry(url), another = entry(url, profile: work)
        var saved = entry(url)
        saved.batch = ArchiveBatch(title: "Friday", saved: true, layout: .init(groups: [], front: nil))
        var h = HistoryEntry(url: url, title: "", lastVisit: Date(), visitCount: 7)
        h.visited(in: nil)
        h.visited(in: work)
        func review(_ archive: [ArchivedItem]) -> SuggestionReview {
            SuggestionReview(url: url, profile: nil, visible: archive, spaceProfile: { _ in nil }, history: h, chromium: false)
        }
        let first = review([one, two, another, saved, entry(url + "/"), entry("https://example.test/doc?q=2#note")])
        #expect(first.archiveIDs == [one.id, two.id])
        #expect(first.savedCount == 1)
        #expect(first.historyCount == 1)
        #expect(first != review([one, entry(url), saved]))
        #expect(first == review([two, saved, one]))
        h.profiles = nil
        #expect(review([]).hasUnattributedRecords)
        #expect(review([]).historyCount == 0)
        #expect(!review([]).canDelete)
    }

    @Test func changingSpacesDoesNotTransferArchivedURLsToTheNewProfile() {
        let space = UUID(), work = UUID()
        let archived = ArchivedItem(archivedAt: Date(), reason: .manual, sourceSpaceID: space, wasPinned: false,
                                    item: .tab(url, parent: nil), sourceProfile: work.uuidString)
        let home = SuggestionReview(url: url, profile: nil, visible: [archived], spaceProfile: { _ in .some(nil) }, history: nil, chromium: false)
        #expect(home.archiveIDs.isEmpty)
        #expect(!home.canDelete)
        let original = SuggestionReview(url: url, profile: work, visible: [archived], spaceProfile: { _ in .some(nil) }, history: nil, chromium: false)
        #expect(original.archiveIDs == [archived.id])
        var legacy = archived
        legacy.sourceProfile = nil
        let old = SuggestionReview(url: url, profile: nil, visible: [legacy], spaceProfile: { _ in nil }, history: nil, chromium: false)
        #expect(!old.canDelete && old.hasUnattributedRecords)

        let container = TabContainer(name: "Office", color: .blue, profileID: work)
        var page = TabData(url: url, title: "")
        page.containerID = container.id
        legacy.item.data = .tab(page)
        legacy.sourceProfile = "default"
        let kept = SuggestionReview(url: url, profile: work, visible: [legacy], spaceProfile: { _ in .some(nil) },
                                    history: nil, chromium: false, containers: [container])
        #expect(kept.archiveIDs == [legacy.id])
    }

    @Test func hidingIsLocalToOneProfileAndClearsWithItsHistory() throws {
        var r = RankingData()
        let work = UUID()
        r.setHidden(true, url: url, profile: work)
        r.setHidden(true, url: url, profile: nil)
        let decoded = try JSONDecoder().decode(RankingData.self, from: JSONEncoder().encode(r))
        #expect(decoded.hiddenURLs(on: work) == [url])
        #expect(decoded.hiddenURLs(on: UUID()).isEmpty)
        let gone = SuggestionDeletion.deleting(url, profile: work, history: [:], ranking: decoded).ranking
        #expect(gone.hiddenURLs(on: work).isEmpty)
        #expect(gone.hiddenURLs(on: nil) == [url])
        #expect(BrowsingDataClear.clearing(.allTime, history: [:], ranking: gone).ranking == RankingData())
    }
}
