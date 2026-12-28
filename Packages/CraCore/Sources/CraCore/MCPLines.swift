import Foundation

/// Splits what arrives on an MCP connection into its newline-ended messages. A message over the limit is skipped up to
/// its newline, not read: it comes out as `.oversize` with its first and last bytes, which hold its id
/// (MCPProtocol.oversizeReply), so the sender is told why and the connection goes on. Memory stays bounded by the limit
/// however long the line. Before this, a line over 1 MB ended the connection: one agent's oversized call took Cra's
/// tools away for the rest of its session (the `Cra --mcp` bridge stopped reading).
public struct MCPLines {
    public enum Piece: Equatable {
        case line(Data)
        case oversize(head: Data, tail: Data)
    }

    /// Bytes kept from each end of a skipped line.
    public static let kept = 256
    public let limit: Int
    private var pending = Data()
    private var skipping: (head: Data, tail: Data)?

    public init(limit: Int = MCPProtocol.messageLimit) {
        self.limit = limit
    }

    /// The messages `data` completes, in order. The caller can immediately reuse its read buffer.
    public mutating func feed(_ data: some ContiguousBytes) -> [Piece] {
        data.withUnsafeBytes { split($0) }
    }

    private mutating func split(_ bytes: UnsafeRawBufferPointer) -> [Piece] {
        guard let base = bytes.baseAddress else { return [] }
        var pieces: [Piece] = []
        // Only the new bytes can contain a newline. Re-scanning pending on each read
        // made a large reply quadratic, and copying the unread suffix did the same for a burst.
        var start = 0
        while start < bytes.count {
            let newline = memchr(base + start, 10, bytes.count - start)
            let end = newline.map { UnsafeRawPointer($0) - base } ?? bytes.count
            let chunk = UnsafeRawBufferPointer(rebasing: bytes[start..<end])
            if let skipped = skipping {
                skipping = (skipped.head, Self.tail(skipped.tail, chunk))
            } else if pending.count + chunk.count > limit {
                var head = Data(pending.prefix(Self.kept))
                head.append(contentsOf: chunk.prefix(Self.kept - head.count))
                skipping = (head, Self.tail(pending, chunk))
                pending = Data()
            } else {
                pending.append(contentsOf: chunk)
            }
            guard end != bytes.count else { break }
            if let skipped = skipping {
                pieces.append(.oversize(head: skipped.head, tail: skipped.tail))
                skipping = nil
            } else {
                pieces.append(.line(pending))
                pending = Data()
            }
            start = end + 1
        }
        return pieces
    }

    private static func tail(_ previous: Data, _ chunk: UnsafeRawBufferPointer) -> Data {
        if chunk.count >= kept { return Data(chunk.suffix(kept)) }
        var bytes = Data(previous.suffix(kept - chunk.count))
        bytes.append(contentsOf: chunk)
        return bytes
    }
}

extension MCPProtocol {
    /// The answer to a skipped message: an error with its id when its first or last bytes show the top-level one
    /// (`{"jsonrpc":"2.0","id":…` at the start, `"id":…}` at the very end), else a null id.
    public static func oversizeReply(head: Data, tail: Data) -> Data {
        let id = oversizeID(head: head, tail: tail) ?? NSNull()
        return (try? JSONSerialization.data(withJSONObject: error(id: id, code: -32600, message: oversizeMessage), options: [.sortedKeys])) ?? Data()
    }

    static func oversizeID(head: Data, tail: Data) -> Any? {
        let value = #"(-?\d{1,15}|"(?:[^"\\]|\\.){0,200}")"#
        let patterns = [(String(decoding: head, as: UTF8.self), #"^\s*\{\s*(?:"jsonrpc"\s*:\s*"2\.0"\s*,\s*)?"id"\s*:\s*"# + value),
                        (String(decoding: tail, as: UTF8.self), #"[,{]\s*"id"\s*:\s*"# + value + #"\s*\}\s*$"#)]
        for (text, pattern) in patterns {
            guard let regex = try? NSRegularExpression(pattern: pattern),
                  let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
                  let range = Range(match.range(at: 1), in: text) else { continue }
            if let parsed = try? JSONSerialization.jsonObject(with: Data(text[range].utf8), options: [.fragmentsAllowed]) { return parsed }
        }
        return nil
    }
}
