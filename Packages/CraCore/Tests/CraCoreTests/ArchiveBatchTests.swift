import CraCore
import Foundation
import Testing

struct ArchiveBatchTests {
    private func pair(saved: Bool = false) -> [ArchivedItem] {
        let now = Date(timeIntervalSince1970: 1_700_000_000)
        let space = UUID(), parent = UUID()
        let pages = (1...2).map { SidebarItem.tab("https://example.org/\($0)", parent: parent) }
        let layout = ArchiveBatch.Layout(groups: [], front: pages.last?.id, picks: true)
        var batch = ArchiveBatch(title: "Estimates", saved: saved, layout: layout)
        return pages.map { tab in
            var entry = ArchivedItem(archivedAt: now, reason: .manual, sourceSpaceID: space, wasPinned: false, item: tab)
            entry.batch = batch
            batch.layout = nil
            return entry
        }
    }

    @Test func removingTheCarrierKeepsTheSurvivingPagesInOneBatch() throws {
        let all = pair(), now = all[0].archivedAt
        let restored = ArchiveBatch.preservingLayouts(in: [all[1]], from: [all[0]])
        #expect(restored.count == 1 && restored.first?.id == all[1].id)
        #expect(restored.first?.batch?.layout?.front == all[1].id)
        let payload = ArchiveSync.payload(archive: all, gone: [:], now: now)
        let remote = try #require(ArchiveSync.decode(ArchiveSync.encode(payload)))
        let merged = ArchiveSync.merge(local: [], gone: [:], remote: remote, inSidebar: [all[0].id], now: now)
        #expect(merged.archive == restored)
        let deleted = ArchiveSync.Payload(entries: [], gone: [all[0].id: now])
        #expect(ArchiveSync.merge(local: all, gone: [:], remote: deleted, inSidebar: [], now: now).archive == restored)
    }

    @Test func explicitlyRemovingAnOldSavedGroupSurvivesSyncAndRelaunch() throws {
        let saved = pair(saved: true)
        var newer = pair()[0]
        newer.archivedAt.addTimeInterval(10)
        let now = newer.archivedAt.addingTimeInterval(10)
        let local = ArchiveSync.Local(archive: [newer] + saved, gone: [:], now: now)
        let read = try JSONDecoder().decode(ArchiveSync.Local.self, from: JSONEncoder().encode(local))
        let removed = ArchiveSync.gone(seen: read.seen, after: [newer], known: [:], now: now)
        #expect(Set(removed.keys) == Set(saved.map(\.id)))
    }

    @Test func savedTabsDoNotCountTowardTheEvictionThreshold() {
        let saved = pair(saved: true)
        var oldest = pair()[0]
        oldest.archivedAt.addTimeInterval(-60)
        let now = saved[0].archivedAt.addingTimeInterval(60)
        let ordinary = (0..<(ArchiveLimit.kept - 1)).map { _ in
            ArchivedItem(archivedAt: now, reason: .manual, sourceSpaceID: nil, wasPinned: false,
                         item: .tab("https://example.org", parent: nil))
        }
        let remaining = ordinary + saved
        let removed = ArchiveSync.gone(before: remaining + [oldest], after: remaining, known: [:], now: now)
        #expect(removed == [oldest.id: now])
        let full = ordinary + [ArchivedItem(archivedAt: now, reason: .manual, sourceSpaceID: nil, wasPinned: false,
                                            item: .tab("https://example.org/full", parent: nil))]
        let removedSaved = ArchiveSync.gone(before: full + saved, after: full, known: [:], now: now)
        #expect(Set(removedSaved.keys) == Set(saved.map(\.id)))
    }

    @Test func savedGroupsAreOutsideTheOrdinaryLimitAndHistoryClear() {
        let ordinary = pair(), saved = pair(saved: true)
        var single = ordinary[0]
        single.batch = nil
        let full = Array(repeating: single, count: ArchiveLimit.kept - 1) + [ordinary[1], ordinary[0]] + saved
        let trimmed = ArchiveLimit.trimmed(full)
        #expect(trimmed.count == ArchiveLimit.kept + saved.count)
        #expect(trimmed[ArchiveLimit.kept - 1].batch?.layout == ordinary[0].batch?.layout)
        #expect(BrowsingDataClear.keptArchive(trimmed, clearing: .allTime) == saved)
        let recent = ArchiveRecent(base: "valid", entries: [single])
        let joined = ArchiveRecent.joined(recent, whole: trimmed, wholeChecksum: "valid", wholeUnreadable: false)
        #expect(joined.archive.suffix(2) == saved[...])
    }
}
