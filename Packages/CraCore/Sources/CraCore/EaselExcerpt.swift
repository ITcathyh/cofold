import Foundation

extension Easel {
    public struct Excerpt: Codable, Equatable, Sendable {
        public let text: String
        public let captured: Date
        public let position: ReadingPosition?
        public var note: String?

        // Local identity hints are optional so a shared copy can carry the source without device IDs.
        public var source: Source?

        public struct Source: Codable, Equatable, Sendable {
            public let tabID: UUID
            public let spaceID: UUID
            public let profileID: UUID?
            public let containerID: UUID?

            public init(tabID: UUID, spaceID: UUID, profileID: UUID?, containerID: UUID?) {
                self.tabID = tabID
                self.spaceID = spaceID
                self.profileID = profileID
                self.containerID = containerID
            }
        }

        public init?(position: ReadingPosition, captured: Date, source: Source) {
            guard let quote = position.quote, !quote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
            text = String(quote.prefix(2_000))
            self.captured = captured
            self.position = position
            self.source = source
        }
    }

    /// Keep the chosen objects and project excerpts into text and source cards without local IDs or anchor context.
    public func sharingItems(_ selected: Set<UUID>) -> Easel {
        var copy = self
        copy.items = items.flatMap { item -> [Item] in
            guard selected.contains(item.id) else { return [] }
            guard case .link(var link) = item.kind, let excerpt = link.excerpt else { return [item] }
            var text = item
            let time = excerpt.captured.formatted(date: .abbreviated, time: .shortened)
            let quote = excerpt.text + "\n\n" + time + (excerpt.note.map { "\n" + $0 } ?? "")
            text.kind = .text(quote, size: 16)
            text.fixedWidth = true
            text.frame.height = max(1, item.frame.height - Self.linkBarHeight)
            link.excerpt = nil
            link.summary = nil
            var source = Item(kind: .link(link), frame: item.frame)
            source.frame.y += text.frame.height
            source.frame.height = Self.linkBarHeight
            return [text, source]
        }
        return copy
    }

    public static func excerptAddress(_ raw: String) -> String? {
        guard let address = webAddress(raw), let url = URLComponents(string: address),
              url.user == nil, url.password == nil else { return nil }
        return address
    }

    public func excerptItem(_ excerpt: Excerpt, url: String, title: String) -> Item {
        let bottom = items.map { $0.frame.y + $0.frame.height }.max() ?? 120
        var link = Link(url: url, title: title, summary: excerpt.text)
        link.excerpt = excerpt
        return Item(kind: .link(link), frame: .init(x: 120, y: bottom + 40, width: 459, height: 252))
    }
}
