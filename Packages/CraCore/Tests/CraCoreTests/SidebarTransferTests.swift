import CraCore
import Foundation
import Testing

struct SidebarTransferTests {
    private func sample() -> SidebarDocument {
        var doc = ArcDataExportTests().sidebar()
        let index = doc.items.firstIndex(where: \.isSplit)!
        var split = SplitData()
        let ids = doc.items[index].children
        split.focusTabID = ids[1]
        split.widthFactors = [ids[0]: 0.38, ids[1]: 0.62]
        split.stacks = SplitStacks(lines: [ids], paneFactors: split.widthFactors)
        doc.items[index].data = .split(split)
        doc.spaces[1].locked = true
        return doc
    }

    @Test func structureRestoresIntoFreshProfilesAndKeepsSplitFocus() throws {
        let doc = sample()
        let backup = SidebarBackup(doc)
        let restored = try SidebarBackup.read(backup.data())
        let merged = restored.adding(to: doc)
        #expect(merged.spaces.count == doc.spaces.count + 1)
        #expect(merged.spaces.starts(with: doc.spaces))
        #expect(merged.items.starts(with: doc.items))
        #expect(merged.spaces.last?.profileID != nil)
        #expect(restored.document.canRecover(deletedProfiles: []))
        let pair = try #require(restored.document.items.first { $0.isSplit })
        #expect(pair.split?.focusTabID == pair.children.last)
        #expect(pair.split?.widthFactors[pair.children[0]] == 0.38)
        #expect(pair.split?.stacks?.order == pair.children)
        #expect(pair.split?.stacks?.paneFactors[pair.children[1]] == 0.62)
        #expect(Set(merged.items.map(\.id)).count == merged.items.count)
        #expect(Set(restored.document.items.map(\.id)).isDisjoint(with: backup.document.items.map(\.id)))
    }

    @Test func excludesPrivateLockedAndNonPortableContentAndRefusesCorruptFiles() throws {
        var doc = sample()
        let parent = doc.spaces[0].todayContainerID
        for url in ["https://user:secret@host/", "https://host/?access_token=secret", "file:///secret", "data:text/html,secret"] {
            let tab = SidebarItem.tab(url, title: "secret", parent: parent)
            doc.items[doc.items.firstIndex { $0.id == parent }!].children.append(tab.id)
            doc.items.append(tab)
        }
        let data = try SidebarBackup(doc).data()
        let json = String(decoding: data, as: UTF8.self)
        for excluded in ["secret", "shop.example", "blank-window", "easel://", "Home"] { #expect(!json.contains(excluded)) }
        doc.spaces[0].theme = .incognito
        #expect(SidebarBackup(doc).document.spaces.isEmpty)
        var file = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
        file["version"] = 100
        #expect(throws: (any Error).self) { try SidebarBackup.read(JSONSerialization.data(withJSONObject: file)) }
        file["version"] = 1
        var sidebar = try #require(file["document"] as? [String: Any])
        var items = try #require(sidebar["items"] as? [[String: Any]])
        items.append(items[0])
        sidebar["items"] = items
        file["document"] = sidebar
        #expect(throws: (any Error).self) { try SidebarBackup.read(JSONSerialization.data(withJSONObject: file)) }
    }

    @Test func savedGroupsKeepOnlySurvivingMembersAndStayOutOfLockedSpaces() throws {
        let doc = sample()
        let items = Dictionary(uniqueKeysWithValues: doc.items.map { ($0.id, $0) })
        let split = try #require(doc.items.first { $0.isSplit })
        let parentID = try #require(split.parentID)
        let record = try #require(ReopenClosedGroup.closing(parentID, item: { items[$0] }, isOpen: { _ in true }))
        let tabs = split.children.compactMap { items[$0] }
        let remaining = try #require(tabs.first)
        let pinned = doc.spaces[0].pinnedContainerID
        let kept = SidebarBackup.Saved(space: doc.spaces[0].id, title: "Saved", tabs: tabs, groups: [record])
        let partial = SidebarBackup.Saved(space: doc.spaces[0].id, title: "Partial", tabs: [remaining], groups: [record])
        let hidden = SidebarBackup.Saved(space: doc.spaces[1].id, title: "Private", tabs: tabs, groups: [record])
        var stripped = doc
        stripped.items.removeAll { $0.isSplit || $0.parentID == split.id }
        for i in stripped.items.indices { stripped.items[i].children.removeAll { $0 == split.id } }
        let restored = try SidebarBackup.read(SidebarBackup(stripped, saved: [kept, partial, hidden]).data()).document
        let parent = try #require(restored.spaces.first?.pinnedContainerID)
        #expect(parent != pinned)
        #expect(restored.items.first { $0.title == "Saved" }?.parentID == parent)
        #expect(restored.items.first { $0.title == "Partial" }?.children.count == 1)
        #expect(!restored.items.contains { $0.title == "Private" })
        #expect(restored.items.filter(\.isSplit).count == 1)
        #expect(restored.items.first { $0.isSplit }?.split?.widthFactors.values.sorted() == [0.38, 0.62])
    }

    @Test func phoneOffersOnlyTheChosenGroupAndSendsNoPageData() throws {
        let doc = sample(), space = doc.spaces[0]
        let groups = MobileContinuation.groups(in: doc, space: space.id, locked: [])
        let pair = try #require(groups.first { $0.isSplit })
        #expect(pair.pages.map(\.url) == ["https://example.com/left", "https://example.com/right"])
        #expect(pair.active == pair.pages.last?.id)
        #expect(MobileContinuation.groups(in: doc, space: space.id, locked: [space.id]).isEmpty)
        #expect(MobileContinuation.groups(in: doc, space: doc.spaces[1].id, locked: []).isEmpty)
        let request = pair.resume(at: Date())
        let pins = PhonePins(requests: [request])
        #expect(!String(decoding: try JSONEncoder().encode(pins), as: UTF8.self).contains("example.com"))
        #expect(pins.applied(to: doc, handled: [], now: Date()) == doc)
        #expect(pins.pending(document: doc, handled: [], now: Date()) == [request])
        #expect(pins.pending(document: doc, handled: [request.id], now: Date()).isEmpty)
        #expect(MobileContinuation.resolve(request, in: doc, locked: []) == pair)
        #expect(MobileContinuation.resolve(request, in: doc, locked: [space.id]) == nil)
        var changed = doc
        changed.items.removeAll { $0.id == pair.active }
        #expect(MobileContinuation.resolve(request, in: changed, locked: []) == nil)
    }

    @Test func comparisonDistinguishesNamesFromIDsAndDoesNotCountHiddenTabs() {
        let local = sample()
        var remote = sample()
        let sameName = SyncComparison(local: local, remote: remote)
        #expect(sameName.remote.count == 1)
        #expect(sameName.remote.first?.difference == .sameName)
        remote = local
        #expect(SyncComparison(local: local, remote: remote).remote.first?.difference == .same)
        remote.items[remote.items.firstIndex(where: \.isSplit)!].title = "Changed"
        #expect(SyncComparison(local: local, remote: remote).remote.first?.difference == .changed)
        remote.spaces[0].locked = true
        #expect(SyncComparison(local: local, remote: remote).remote.isEmpty)
    }
}
