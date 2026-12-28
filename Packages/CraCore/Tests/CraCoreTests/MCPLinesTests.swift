import CraCore
import Foundation
import Testing

/// A message over the limit is answered and skipped; the connection, and the agent's tools with it, go on.
struct MCPLinesTests {
    private func text(_ pieces: [MCPLines.Piece]) -> [String] {
        pieces.map {
            switch $0 {
            case .line(let data): return String(decoding: data, as: UTF8.self)
            case .oversize: return "<oversize>"
            }
        }
    }

    @Test func linesSplitAcrossReads() {
        var lines = MCPLines(limit: 100)
        #expect(text(lines.feed(Data("{\"a\":1}\n{\"b\"".utf8))) == ["{\"a\":1}"])
        #expect(text(lines.feed(Data(":2}\n\n".utf8))) == ["{\"b\":2}", ""])
    }

    @Test func reusingTheReadBufferKeepsCompleteAndPartialLinesIntact() {
        var lines = MCPLines(limit: 24)
        var buffer = Array("first complete message\nsecond partial message".utf8)
        let first = lines.feed(buffer[...])
        for i in buffer.indices { buffer[i] = 0 }
        #expect(text(first) == ["first complete message"])
        #expect(text(lines.feed(Data("!\n".utf8))) == ["second partial message!"])
    }

    @Test func anOversizeLineIsSkippedAndTheNextOneReads() {
        var lines = MCPLines(limit: 100)
        let big = #"{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"text":""# + String(repeating: "x", count: 300) + #""}}"#
        #expect(text(lines.feed(Data((big + "\n{\"ok\":1}\n").utf8))) == ["<oversize>", "{\"ok\":1}"])
        // Arriving in pieces, with no newline for longer than the limit: still skipped, never held whole.
        var slow = MCPLines(limit: 100)
        var pieces: [MCPLines.Piece] = []
        pieces += slow.feed(Data(#"{"jsonrpc":"2.0","method":"tools/call","params":{"text":""#.utf8))
        for _ in 0..<50 { pieces += slow.feed(Data(String(repeating: "y", count: 1000).utf8)) }
        pieces += slow.feed(Data(#""},"id":"abc"}"#.utf8))
        #expect(pieces.isEmpty)
        pieces += slow.feed(Data("\n{\"next\":true}\n".utf8))
        #expect(text(pieces) == ["<oversize>", "{\"next\":true}"])
        guard case .oversize(let head, let tail) = pieces[0] else { Issue.record("not skipped"); return }
        #expect(head.count <= MCPLines.kept && tail.count <= MCPLines.kept)
        let reply = String(decoding: MCPProtocol.oversizeReply(head: head, tail: tail), as: UTF8.self)
        #expect(reply.contains(#""id":"abc""#) && reply.contains("-32600") && reply.contains("over 1 MB"))
    }

    @Test func boundariesAndBatchedLinesAreIndependentOfReadSize() {
        let bytes = Data((0..<1024).map { UInt8(65 + $0 % 26) })
        let over = bytes + Data([33])
        let batch = bytes + Data([10]) + over + Data("\n\nnext\npartial".utf8)
        let expected: [MCPLines.Piece] = [
            .line(bytes), .oversize(head: Data(over.prefix(MCPLines.kept)), tail: Data(over.suffix(MCPLines.kept))),
            .line(Data()), .line(Data("next".utf8)), .line(Data("partial".utf8))
        ]
        for size in [1, 17, 256, 512, 1024, 1025, 1500, batch.count] {
            var lines = MCPLines(limit: bytes.count)
            var pieces: [MCPLines.Piece] = []
            for start in stride(from: 0, to: batch.count, by: size) {
                pieces += lines.feed(batch[start..<min(start + size, batch.count)])
            }
            pieces += lines.feed(Data([10]))
            #expect(pieces == expected)
        }
    }

    @Test func theReplyCarriesTheTopLevelIDOnly() {
        func id(_ head: String, _ tail: String) -> String {
            String(decoding: MCPProtocol.oversizeReply(head: Data(head.utf8), tail: Data(tail.utf8)), as: UTF8.self)
        }
        #expect(id(#"{"jsonrpc":"2.0","id":42,"method":"tools/call","#, "xxxx\"}}").contains(#""id":42"#))
        #expect(id(#"{"id":"r-1","method""#, "").contains(#""id":"r-1""#))
        #expect(id(#"{"method":"tools/call","params":{"#, #"xx"},"jsonrpc":"2.0","id":9}"#).contains(#""id":9"#))
        // An id inside params, or one that isn't at the very end, isn't the request's.
        #expect(id(#"{"method":"tools/call","params":{"id":3,"#, #"xx","id":5}}"#).contains(#""id":null"#))
    }
}
