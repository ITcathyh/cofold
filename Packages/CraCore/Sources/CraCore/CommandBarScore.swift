import Foundation

/// How well typed text matches a tab, an archived tab or a visited page in the command bar (GitHub #617).
/// The same rules SuggestionEngine had; at 5,000 tabs they ran on Swift strings, grapheme by grapheme,
/// and scoring alone took about 16 ms a keystroke. An ASCII query against ASCII text (nearly every title
/// and address) is matched on UTF-8 bytes. Titles mixing printable ASCII, common Latin letters, basic Han
/// ideographs and punctuation can also use byte matches. Other text still goes through String.
public enum CommandBarScore {
    /// One row's text, prepared once per bar opening.
    public struct Key: Sendable {
        final class NonAscii: Sendable {
            let nfcTitle: String?
            let nfcUrl: String?
            let nfcHost: String?
            let nfcBareHost: String?
            let words: [Substring]

            init(nfcTitle: String?, nfcUrl: String?, nfcHost: String?, nfcBareHost: String?, words: [Substring]) {
                self.nfcTitle = nfcTitle
                self.nfcUrl = nfcUrl
                self.nfcHost = nfcHost
                self.nfcBareHost = nfcBareHost
                self.words = words
            }
        }

        public let title: String
        public let url: String
        public let host: String
        let titleAscii: Bool
        let simpleTitle: Bool
        let urlAscii: Bool
        let hostAscii: Bool
        let byteMask: UInt32
        let nonAscii: NonAscii?

        public var words: [Substring] {
            if let nonAscii, !simpleTitle { return nonAscii.words }
            return title.split(whereSeparator: { !$0.isLetter && !$0.isNumber })
        }

        public var bareHost: String {
            host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
        }

        var nfcTitle: String { nonAscii?.nfcTitle ?? title }
        var nfcUrl: String { nonAscii?.nfcUrl ?? url }
        var nfcHost: String { nonAscii?.nfcHost ?? host }

        /// `title` and `url` already lowercased; `host` from the address, lowercased.
        public init(title: String, url: String, host: String) {
            var title = title
            title.makeContiguousUTF8()
            var url = url
            url.makeContiguousUTF8()
            var host = host
            host.makeContiguousUTF8()
            self.title = title
            self.url = url
            self.host = host
            // Printable ASCII only: "\r\n" is one Character to String, two bytes here.
            // A trailing ellipsis from humanURL truncation is already NFC and never combines with ASCII.
            let titleMask = Self.asciiMask(title)
            let urlMask = Self.asciiMask(url, allowEllipsis: true)
            let hostMask = Self.asciiMask(host)
            titleAscii = titleMask != nil
            let simpleMask = titleMask ?? Self.simpleTitleMask(title)
            simpleTitle = simpleMask != nil
            urlAscii = urlMask != nil
            hostAscii = hostMask != nil
            byteMask = (simpleMask ?? .max) | (urlMask ?? .max) | (hostMask ?? .max)
            if simpleTitle && urlAscii && hostAscii {
                self.nonAscii = nil
            } else {
                let nfcTitle: String?
                let words: [Substring]
                if simpleTitle {
                    nfcTitle = nil
                    words = []
                } else {
                    var s = title.precomposedStringWithCanonicalMapping
                    s.makeContiguousUTF8()
                    nfcTitle = s
                    words = title.split(whereSeparator: { !$0.isLetter && !$0.isNumber })
                }
                let nfcUrl: String?
                if urlAscii {
                    nfcUrl = nil
                } else {
                    var s = url.precomposedStringWithCanonicalMapping
                    s.makeContiguousUTF8()
                    nfcUrl = s
                }
                let nfcHost: String?
                let nfcBareHost: String?
                if hostAscii {
                    nfcHost = nil
                    nfcBareHost = nil
                } else {
                    var h = host.precomposedStringWithCanonicalMapping
                    h.makeContiguousUTF8()
                    nfcHost = h
                    if host.hasPrefix("www.") {
                        var b = String(host.dropFirst(4)).precomposedStringWithCanonicalMapping
                        b.makeContiguousUTF8()
                        nfcBareHost = b
                    } else {
                        nfcBareHost = h
                    }
                }
                self.nonAscii = NonAscii(nfcTitle: nfcTitle, nfcUrl: nfcUrl, nfcHost: nfcHost, nfcBareHost: nfcBareHost, words: words)
            }
        }

        static func printable(_ b: UInt8) -> Bool { b >= 0x20 && b < 0x80 }

        // Each accepted scalar is already NFC and a whole Character among the others.
        // The non-ASCII letters are Latin-1, Latin Extended-A and basic Han ideographs.
        static func simpleTitleMask(_ title: String) -> UInt32? {
            var mask: UInt32 = 0
            for scalar in title.unicodeScalars {
                switch scalar {
                case " "..."\u{7F}": mask |= 1 &<< scalar.value
                case "À"..."Ö", "Ø"..."ö", "ø"..."ſ", "\u{4E00}"..."\u{9FFF}": break
                case "·", "–", "—", "‘", "’", "“", "”", "•", "…", "、", "。", "〈", "〉", "《", "》",
                     "「", "」", "【", "】", "！", "，", "：", "；", "？", "（", "）": break
                default: return nil
                }
            }
            return mask
        }

        // The low five bits of each byte select one of 32 bits. Collisions only mean we score
        // more rows. Fields that may need normalization permit every bit.
        static func asciiMask(_ s: String, allowEllipsis: Bool = false) -> UInt32? {
            CommandBarScore.withUTF8(s) { buf in
                var end = buf.count
                if allowEllipsis && end >= 3 && buf[end - 3] == 0xE2 && buf[end - 2] == 0x80 && buf[end - 1] == 0xA6 {
                    end -= 3
                }
                var mask: UInt32 = 0
                for i in 0..<end {
                    let b = buf[i]
                    guard printable(b) else { return nil }
                    mask |= 1 &<< b
                }
                return mask
            }
        }
    }

    static func isWordByte(_ b: UInt8) -> Bool { (b >= 0x30 && b <= 0x39) || (b >= 0x61 && b <= 0x7A) || (b >= 0x41 && b <= 0x5A) }

    /// Typed text, prepared once per keystroke rather than once per row.
    public struct Query: Sendable {
        public let text: String
        let ascii: Bool
        let allWordCharacters: Bool
        let byteMask: UInt32
        let requiresUnicode: Bool
        let canFuzzyMatch: Bool
        /// NFC, as a key's bytes are.
        let bytes: [UInt8]
        /// The words `stringScore` splits it into, with their NFC bytes and whether those are printable ASCII.
        let tokens: [(text: String, bytes: [UInt8], ascii: Bool)]

        /// Whether rows are scored at all: false past `maxQueryBytes`.
        let matches: Bool

        /// `text` already lowercased.
        public init(_ input: String) {
            text = input
            matches = input.utf8.count <= CommandBarScore.maxQueryBytes
            // Keep pasted text for the search or URL, but prepare no scoring data beyond the limit.
            let text = matches ? input : ""
            let ascii = text.utf8.allSatisfy(Key.printable)
            self.ascii = ascii
            let bytes = { (s: String) in Array((ascii ? s : s.precomposedStringWithCanonicalMapping).utf8) }
            let qb = bytes(text)
            self.bytes = qb
            byteMask = qb.reduce(0) { $1 == 0x20 || $1 >= 0x80 ? $0 : $0 | (1 &<< $1) }
            // A simple key can still have a trailing ellipsis on its URL. Check normalized bytes:
            // a Greek question mark, for example, normalizes to an ASCII semicolon.
            requiresUnicode = !ascii && !qb.allSatisfy(Key.printable) && !text.contains("…")
            canFuzzyMatch = ascii ? qb.count >= 3 : text.count >= 3
            self.allWordCharacters = ascii ? qb.allSatisfy(CommandBarScore.isWordByte) : text.allSatisfy { $0.isLetter || $0.isNumber }
            tokens = text.split(separator: " ").map { (String($0), bytes(String($0)), $0.utf8.allSatisfy(Key.printable)) }
        }
    }

    /// Typed text longer than this matches no row. It was pasted to be searched or opened, and scoring each of its
    /// words against every row froze the bar: over a minute for 100 KB of text at 5,000 rows.
    public static let maxQueryBytes = 2_048

    /// The score for lowercased query `q`: 0 when nothing matches.
    public static func score(_ q: String, _ key: Key) -> Double { score(Query(q), key) }

    /// Whether hits for `q` (rows with score > 0) can serve as a narrowing seed for subsequent prefix extensions.
    public static func isNarrowable(_ q: String) -> Bool {
        !q.isEmpty && !q.contains(" ") && q.utf8.allSatisfy(Key.printable)
    }

    /// Whether every row that matches `current` (score > 0) must already have matched `previous` (score > 0),
    /// so `current` can narrow `previous`'s hits instead of rescanning the whole index. Crossing from fewer than
    /// 3 characters to 3 or more turns fuzzy matching on and cannot narrow.
    public static func canNarrow(from previous: String, to current: String) -> Bool {
        guard !previous.isEmpty, current.hasPrefix(previous) else { return false }
        if current == previous { return true }
        guard isNarrowable(previous), isNarrowable(current) else { return false }
        return previous.count >= 3 || current.count < 3
    }

    public static func score(_ query: Query, _ key: Key) -> Double {
        score(query, key, requireAllWords: false)
    }

    /// The archive and history discard partial word matches (always below 30) before adding any boosts.
    /// They can stop at the first missing word. Single-word fuzzy scores still seed prefix narrowing.
    public static func score(_ query: Query, _ key: Key, requireAllWords: Bool) -> Double {
        guard query.matches else { return 0 }
        // Even a scattered match needs each non-space ASCII byte in the normalized query.
        // Tabs may match just one of several words.
        if requireAllWords || query.tokens.count <= 1 {
            if key.byteMask & query.byteMask != query.byteMask { return 0 }
            if query.requiresUnicode && key.titleAscii && key.nonAscii == nil { return 0 }
        }
        if query.ascii { return asciiQueryScore(query, key, requireAllWords: requireAllWords) }
        return unicodeScore(query, key, requireAllWords: requireAllWords)
    }

    // MARK: Bytes

    @inline(__always)
    private static func withUTF8<R>(_ s: String, _ body: (UnsafeBufferPointer<UInt8>) -> R) -> R {
        if let result = s.utf8.withContiguousStorageIfAvailable(body) { return result }
        var copy = s
        copy.makeContiguousUTF8()
        return copy.utf8.withContiguousStorageIfAvailable(body)!
    }

    @inline(__always)
    private static func findBytes(_ hay: UnsafeBufferPointer<UInt8>, from offset: Int, _ needle: UnsafeBufferPointer<UInt8>) -> Int? {
        let remaining = hay.count - offset
        guard remaining >= needle.count else { return nil }
        if needle.isEmpty { return offset }
        guard let hBase = hay.baseAddress, let nBase = needle.baseAddress else { return nil }
        let start = hBase + offset
        let found: UnsafeMutableRawPointer?
        if needle.count == 1 {
            found = memchr(start, Int32(nBase[0]), remaining)
        } else {
            found = memmem(start, remaining, nBase, needle.count)
        }
        guard let found else { return nil }
        return UnsafeRawPointer(found) - UnsafeRawPointer(hBase)
    }

    @inline(__always)
    private static func hasPrefix(_ s: UnsafeBufferPointer<UInt8>, _ p: UnsafeBufferPointer<UInt8>) -> Bool {
        guard s.count >= p.count else { return false }
        for i in 0..<p.count where s[i] != p[i] { return false }
        return true
    }

    @inline(__always)
    private static func contains(_ s: UnsafeBufferPointer<UInt8>, _ p: UnsafeBufferPointer<UInt8>) -> Bool {
        if p.isEmpty { return true }
        return findBytes(s, from: 0, p) != nil
    }

    private static func hasPrefixUTF8(_ s: String, _ p: [UInt8]) -> Bool {
        withUTF8(s) { sBuf in p.withUnsafeBufferPointer { hasPrefix(sBuf, $0) } }
    }

    private static func containsUTF8(_ s: String, _ p: [UInt8]) -> Bool {
        if p.isEmpty { return true }
        return withUTF8(s) { sBuf in p.withUnsafeBufferPointer { contains(sBuf, $0) } }
    }

    private static func fuzzy(_ q: UnsafeBufferPointer<UInt8>, in text: UnsafeBufferPointer<UInt8>) -> Double? {
        guard q.count >= 3 else { return nil }
        var i = 0, gaps = 0, inGap = false
        for qi in 0..<q.count {
            let c = q[qi]
            var found = false
            while i < text.count {
                let x = text[i]; i += 1
                if x == c { found = true; break }
                inGap = true
            }
            if !found { return nil }
            if inGap { gaps += 1; inGap = false }
        }
        return max(0, 1 - Double(gaps) / Double(q.count))
    }

    private static func fuzzyUTF8(_ q: [UInt8], in text: String) -> Double? {
        guard q.count >= 3 else { return nil }
        return withUTF8(text) { tBuf in q.withUnsafeBufferPointer { fuzzy($0, in: tBuf) } }
    }

    private static func titleScoreBytes(_ query: Query, title: String) -> Double {
        let qb = query.bytes
        if qb.isEmpty { return 100 }
        return withUTF8(title) { tBuf in
            qb.withUnsafeBufferPointer { qBuf in
                if let first = findBytes(tBuf, from: 0, qBuf) {
                    if first == 0 { return 100 }
                    if query.allWordCharacters {
                        var idx = first
                        while true {
                            // Among simple scalars only Latin letters start with C3...C5 (two bytes),
                            // and only Han letters start with E4...E9 (three bytes).
                            let previous = tBuf[idx - 1]
                            let midWord = previous < 0x80 ? isWordByte(previous)
                                : (idx >= 2 && (0xC3...0xC5).contains(tBuf[idx - 2]))
                                || (idx >= 3 && (0xE4...0xE9).contains(tBuf[idx - 3]))
                            if !midWord { return 85 }
                            guard let next = findBytes(tBuf, from: idx + 1, qBuf) else { break }
                            idx = next
                        }
                    }
                    return 65
                }
                guard query.canFuzzyMatch, let f = fuzzy(qBuf, in: tBuf) else { return 0 }
                // For a non-ASCII query, verify whole Characters and count gaps between them.
                if query.ascii { return 25 + 25 * f }
                if let f = fuzzy(query.text, in: title) { return 25 + 25 * f }
                return 0
            }
        }
    }

    private static func hostScoreAscii(_ qb: [UInt8], host: String) -> Double {
        withUTF8(host) { hBuf in
            let hasWWW = hBuf.count >= 4 && hBuf[0] == 0x77 && hBuf[1] == 0x77 && hBuf[2] == 0x77 && hBuf[3] == 0x2E
            let bareBuf = hasWWW ? UnsafeBufferPointer(rebasing: hBuf[4...]) : hBuf
            return qb.withUnsafeBufferPointer { qBuf in
                if hasPrefix(bareBuf, qBuf) || (hasWWW && hasPrefix(hBuf, qBuf)) { return 95 }
                if contains(bareBuf, qBuf) { return 70 }
                return 0
            }
        }
    }

    private static func containsBareHostUTF8(_ key: Key, _ needle: [UInt8]) -> Bool {
        if key.hostAscii {
            return withUTF8(key.host) { hBuf in
                let hasWWW = hBuf.count >= 4 && hBuf[0] == 0x77 && hBuf[1] == 0x77 && hBuf[2] == 0x77 && hBuf[3] == 0x2E
                let bareBuf = hasWWW ? UnsafeBufferPointer(rebasing: hBuf[4...]) : hBuf
                return needle.withUnsafeBufferPointer { contains(bareBuf, $0) }
            }
        }
        return containsUTF8(key.nonAscii?.nfcBareHost ?? key.nfcHost, needle)
    }

    static func asciiQueryScore(_ query: Query, _ key: Key, requireAllWords: Bool) -> Double {
        let qb = query.bytes
        var score = 0.0
        if query.tokens.count > 1 {
            if key.simpleTitle {
                if hasPrefixUTF8(key.title, qb) { return 95 }
            } else if hasPrefixUTF8(key.nfcTitle, qb), key.title.hasPrefix(query.text) {
                return 95
            }
            var hits = 0
            for token in query.tokens {
                let inTitle = key.simpleTitle
                    ? containsUTF8(key.title, token.bytes)
                    : (containsUTF8(key.nfcTitle, token.bytes) && key.title.contains(token.text))
                if inTitle {
                    hits += 1
                    continue
                }
                let inUrl = key.urlAscii
                    ? containsUTF8(key.url, token.bytes)
                    : (containsUTF8(key.nfcUrl, token.bytes) && key.url.contains(token.text))
                if inUrl { hits += 1 } else if requireAllWords { return 0 }
            }
            if hits == query.tokens.count { score = 75 } else if hits > 0 { score = 30 * Double(hits) / Double(query.tokens.count) }
            return score
        }

        if key.simpleTitle {
            score = titleScoreBytes(query, title: key.title)
        } else {
            let q = query.text
            let nfcTitle = key.nfcTitle
            let inTitle = containsUTF8(nfcTitle, qb)
            if inTitle, key.title.hasPrefix(q) { score = 100 }
            else if inTitle, key.words.contains(where: { $0.hasPrefix(q) }) { score = 85 }
            else if inTitle, key.title.contains(q) { score = 65 }
            else if fuzzyUTF8(qb, in: nfcTitle) != nil, let f = fuzzy(q, in: key.title) { score = 25 + 25 * f }
        }

        if score == 100 { return score }
        let hostMatched: Bool
        if key.hostAscii {
            let hs = hostScoreAscii(qb, host: key.host)
            if hs > 0 {
                score = max(score, hs)
                hostMatched = true
            } else {
                hostMatched = false
            }
        } else {
            let q = query.text
            let bareHost = key.bareHost
            let nfcHost = key.nfcHost
            let nfcBareHost = key.nonAscii?.nfcBareHost ?? nfcHost
            if (containsUTF8(nfcBareHost, qb) && bareHost.hasPrefix(q)) || (containsUTF8(nfcHost, qb) && key.host.hasPrefix(q)) {
                score = max(score, 95)
                hostMatched = true
            } else if containsUTF8(nfcBareHost, qb), bareHost.contains(q) {
                score = max(score, 70)
                hostMatched = true
            } else {
                hostMatched = false
            }
        }
        if !hostMatched && score < 55 {
            if key.urlAscii {
                if containsUTF8(key.url, qb) { score = max(score, 55) }
            } else if containsUTF8(key.nfcUrl, qb), key.url.contains(query.text) {
                score = max(score, 55)
            }
        }
        return score
    }

    // MARK: Any other text

    /// `stringScore`'s answer for text that isn't all ASCII (an accented title or query), without walking Characters
    /// on rows that can't match: at 5,000 rows a query of a few words took hundreds of milliseconds a keystroke, as
    /// String's `contains` compares Character by Character. Both sides' bytes are NFC, so a match String finds is
    /// there in the bytes too: no byte match is no match. A byte match is checked on Characters, as an accent or a
    /// joined emoji can share bytes with text String doesn't match.
    static func unicodeScore(_ query: Query, _ key: Key, requireAllWords: Bool) -> Double {
        let q = query.text, qb = query.bytes, t = key.title, u = key.url, host = key.host
        var score = 0.0
        if query.tokens.count > 1 {
            let nfcTitle = key.nfcTitle, nfcUrl = key.nfcUrl
            if hasPrefixUTF8(nfcTitle, qb), key.simpleTitle || t.hasPrefix(q) { return 95 }
            var hits = 0
            lazy var joined = t + " " + u
            for token in query.tokens {
                // A token with a space byte (a space and a combining mark) may span the join: String decides.
                let inTitle = containsUTF8(nfcTitle, token.bytes)
                let inURL = !inTitle && containsUTF8(nfcUrl, token.bytes)
                let hit: Bool
                if !inTitle && !inURL && !token.bytes.contains(0x20) {
                    hit = false
                } else if inTitle ? key.simpleTitle : token.ascii && key.urlAscii {
                    hit = true
                } else {
                    hit = joined.contains(token.text)
                }
                if hit { hits += 1 } else if requireAllWords { return 0 }
            }
            if hits == query.tokens.count { score = 75 } else if hits > 0 { score = 30 * Double(hits) / Double(query.tokens.count) }
            return score
        }
        if key.simpleTitle {
            score = titleScoreBytes(query, title: t)
            if score == 100 { return score }
        } else {
            let nfcTitle = key.nfcTitle
            let inTitle = containsUTF8(nfcTitle, qb)
            if inTitle, t.hasPrefix(q) { return 100 }
            else if inTitle, key.words.contains(where: { $0.hasPrefix(q) }) { score = 85 }
            else if inTitle, t.contains(q) { score = 65 }
            else if query.canFuzzyMatch, fuzzyUTF8(qb, in: nfcTitle) != nil, let f = fuzzy(q, in: t) { score = 25 + 25 * f }
        }
        // Neither ASCII field can match a query that still needs Unicode after normalization.
        if query.requiresUnicode && key.hostAscii && key.urlAscii { return score }
        if (containsBareHostUTF8(key, qb) && key.bareHost.hasPrefix(q)) || (containsUTF8(key.nfcHost, qb) && host.hasPrefix(q)) { score = max(score, 95) }
        else if containsBareHostUTF8(key, qb), key.bareHost.contains(q) { score = max(score, 70) }
        else if score < 55, containsUTF8(key.nfcUrl, qb), u.contains(q) { score = 55 }
        return score
    }

    // MARK: Strings (the reference for the byte paths)

    static func stringScore(_ q: String, _ key: Key) -> Double {
        let t = key.title, u = key.url, host = key.host, bareHost = key.bareHost
        var score = 0.0
        let tokens = q.split(separator: " ").map(String.init)
        if tokens.count > 1 {
            let hay = t + " " + u
            let hits = tokens.filter { hay.contains($0) }.count
            if hits == tokens.count { score = 75 } else if hits > 0 { score = 30 * Double(hits) / Double(tokens.count) }
            if t.hasPrefix(q) { score = 95 }
            return score
        }
        if t.hasPrefix(q) { score = 100 }
        else if key.words.contains(where: { $0.hasPrefix(q) }) { score = 85 }
        else if t.contains(q) { score = 65 }
        else if let f = fuzzy(q, in: t) { score = 25 + 25 * f }
        if bareHost.hasPrefix(q) || host.hasPrefix(q) { score = max(score, 95) }
        else if bareHost.contains(q) { score = max(score, 70) }
        else if u.contains(q) { score = max(score, 55) }
        return score
    }

    static func fuzzy(_ q: String, in text: String) -> Double? {
        guard q.count >= 3 else { return nil }
        var it = text.makeIterator()
        var gaps = 0
        var inGap = false
        for c in q {
            var found = false
            while let x = it.next() {
                if x == c { found = true; break }
                inGap = true
            }
            if !found { return nil }
            if inGap { gaps += 1; inGap = false }
        }
        return max(0, 1 - Double(gaps) / Double(q.count))
    }
}
