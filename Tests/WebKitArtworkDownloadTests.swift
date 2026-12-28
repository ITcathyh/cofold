import Foundation

enum WebKitArtworkDownloadTests {
    private static func check(_ condition: Bool, _ message: String) {
        guard condition else {
            print("FAIL: \(message)")
            exit(1)
        }
    }

    static func run() async {
        // Some responses never finish. A missing cancellation must fail the harness instead of hanging the suite.
        let watchdog = DispatchWorkItem { check(false, "artwork download did not terminate") }
        DispatchQueue.global().asyncAfter(deadline: .now() + 15, execute: watchdog)
        defer { watchdog.cancel() }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [ArtworkProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }

        @Sendable func fetch(_ path: String) async -> Data? {
            await WebKitArtworkDownload.fetch(URL(string: "https://artwork.invalid/\(path)")!, session: session)
        }

        for path in ["error", "declared", "over", "empty", "broken"] {
            let result = await fetch(path)
            let tasks = await session.allTasks
            check(result == nil && tasks.allSatisfy { $0.state == .completed || $0.state == .canceling },
                  "\(path) must stop without returning a partial cover")
        }
        let inline = await WebKitArtworkDownload.fetch(URL(string: "data:,inline")!, session: session)
        check(inline == nil, "inline covers do not use the icon session")

        let pending = Task { await fetch("pending") }
        for await _ in ArtworkProtocol.started.stream.prefix(1) { pending.cancel() }
        let cancelled = await pending.value
        let outstanding = await session.allTasks
        check(cancelled == nil && outstanding.isEmpty, "cancelling discards the prefix and ends the transfer")

        async let limit = fetch("limit")
        async let redirected = fetch("redirect")
        let covers = await (limit, redirected)
        check(covers.0 == Data(repeating: 7, count: NowPlayingArtworkRoute.maxBytes), "unknown-length cover exactly at limit")
        check(covers.1 == Data([1, 2, 3]), "redirected cover keeps its own chunks in order")
    }
}

/// Rejected responses never finish on their own. The downloader must stop at the headers or the first excess byte.
private final class ArtworkProtocol: URLProtocol {
    static let started = AsyncStream<Void>.makeStream()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let url = request.url!, path = url.lastPathComponent
        let limit = NowPlayingArtworkRoute.maxBytes
        if path == "redirect" {
            let to = url.deletingLastPathComponent().appendingPathComponent("cover")
            let response = HTTPURLResponse(url: url, statusCode: 302, httpVersion: "HTTP/1.1", headerFields: ["Location": to.absoluteString])!
            client?.urlProtocol(self, wasRedirectedTo: URLRequest(url: to), redirectResponse: response)
            return
        }
        var fields = [String: String]()
        if path == "declared" { fields["Content-Length"] = String(limit + 1) }
        if path == "cover" { fields["Content-Length"] = "3" }
        let response = HTTPURLResponse(url: url, statusCode: path == "error" ? 503 : 200, httpVersion: "HTTP/1.1", headerFields: fields)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        switch path {
        case "error", "declared":
            // URLSession can hold back a tiny prefix while it determines the response type.
            client?.urlProtocol(self, didLoad: Data(repeating: 1, count: 1024))
            return
        case "empty": break
        case "over", "limit":
            let chunk = Data(repeating: 7, count: limit / 4)
            for _ in 0..<4 { client?.urlProtocol(self, didLoad: chunk) }
            if path == "over" { client?.urlProtocol(self, didLoad: Data([8])); return }
        default:
            client?.urlProtocol(self, didLoad: Data([1, 2]))
            if path == "pending" { Self.started.continuation.yield(()); return }
            if path == "broken" { client?.urlProtocol(self, didFailWithError: URLError(.networkConnectionLost)); return }
            client?.urlProtocol(self, didLoad: Data([3]))
        }
        client?.urlProtocolDidFinishLoading(self)
    }
}
