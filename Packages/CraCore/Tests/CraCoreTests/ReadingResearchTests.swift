import Foundation
import Testing
@testable import CraCore

struct ReadingResearchTests {
    @Test func excerptRoundTripsWithItsSource() throws {
        let saved = try #require(ReadingPosition.read(#"{"paragraph":"A quote with context","quote":"A quote","progress":0.35,"path":[1,3],"blockID":"section"}"#))
        let source = Easel.Excerpt.Source(tabID: UUID(), spaceID: UUID(), profileID: UUID(), containerID: nil)
        let captured = Date(timeIntervalSinceReferenceDate: 500)
        let excerpt = try #require(Easel.Excerpt(position: saved, captured: captured, source: source))
        var easel = Easel()
        let item = easel.excerptItem(excerpt, url: "https://example.com/notes#section", title: "Notes")
        easel.items.append(item)
        let restored = try JSONDecoder().decode(Easel.self, from: JSONEncoder().encode(easel))
        #expect(restored == easel)
        #expect(restored.excerptItem(excerpt, url: "https://example.com/", title: "More Notes").frame.y == item.frame.y + item.frame.height + 40)
        #expect(excerpt.text == "A quote" && excerpt.position?.blockID == "section" && excerpt.source == source && excerpt.captured == captured)
        #expect(Easel.excerptAddress("https://user:secret@example.com/path") == nil)
        #expect(Easel.excerptAddress("file:///private/document.pdf") == nil)
        #expect(ReadingPosition.samePage("https://example.com/a#notes", "https://example.com/a#notes:~:text=example"))
        #expect(!ReadingPosition.samePage("https://example.com/a#notes", "https://example.com/a#different"))
    }

    @Test func watchedUpdatesKeepNewEventsAndDistinguishSignIn() throws {
        let date = Date(timeIntervalSinceReferenceDate: 500)
        let watch = PageWatch(url: "https://example.com/notes", title: "Notes", createdAt: date)
        var watches = PageWatches(watches: [watch])
        watches = watches.recording(.loaded(lines: ["In stock"], answer: nil), for: watch.id, at: date)
        watches = watches.recording(.failed(.signIn), for: watch.id, at: date + 1)
        let rendered = try #require(watches.watch(id: watch.id)).updates
        #expect(rendered.map(\.reason) == [.signIn])
        watches = watches.recording(.failed(.load), for: watch.id, at: date + 2)
        watches = watches.acknowledging(id: watch.id, events: rendered)
        #expect(watches.watch(id: watch.id)?.updates.map(\.reason) == [.load])
        let latest = try #require(watches.watch(id: watch.id))
        watches = watches.acknowledging(id: watch.id, events: latest.updates)
        #expect(watches.watch(id: watch.id)?.updates.isEmpty == true)
        watches = watches.recording(.failed(.load), for: watch.id, at: date + 3)
        #expect(watches.watch(id: watch.id)?.updates.isEmpty == true)
        watches = watches.pausing(id: watch.id, paused: true)
        let persisted = try JSONDecoder().decode(PageWatches.self, from: JSONEncoder().encode(watches))
        #expect(persisted.next(now: date + 500_000) == nil)
        #expect(persisted.watch(id: watch.id)?.history.last?.acknowledged == true)
        #expect(persisted.pausing(id: watch.id, paused: false).next(now: date + 500_000)?.id == watch.id)
    }
}
