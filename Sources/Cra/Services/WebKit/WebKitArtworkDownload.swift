import Foundation

/// One delegate per artwork request. The shared icon session serializes its callbacks on its delegate queue.
final class WebKitArtworkDownload: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    static func fetch(_ url: URL, session: URLSession) async -> Data? {
        guard !Task.isCancelled, NowPlayingArtworkRoute.route(for: url.absoluteString, pageHasDevTools: false) == .direct else { return nil }
        let task = session.dataTask(with: url)
        return await withTaskCancellationHandler {
            await withCheckedContinuation { done in
                task.delegate = WebKitArtworkDownload(done)
                if Task.isCancelled { task.cancel() } else { task.resume() }
            }
        } onCancel: {
            // Cancellation before the delegate is installed is picked up above. Only the delegate resumes the caller.
            if task.delegate is WebKitArtworkDownload { task.cancel() }
        }
    }

    private let done: CheckedContinuation<Data?, Never>
    private var body: Data? = Data()

    private init(_ done: CheckedContinuation<Data?, Never>) {
        self.done = done
    }

    private func accepts(_ response: URLResponse?, received: Int) -> Bool {
        guard let http = response as? HTTPURLResponse else { return false }
        return NowPlayingArtworkRoute.accepts(status: http.statusCode, expected: http.expectedContentLength, received: received)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        completionHandler(accepts(response, received: 1) ? .allow : .cancel)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive chunk: Data) {
        guard let count = body?.count else { return }
        guard chunk.count <= NowPlayingArtworkRoute.maxBytes - count else {
            body = nil
            dataTask.cancel()
            return
        }
        body?.append(chunk)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let keep = error == nil && accepts(task.response, received: body?.count ?? 0)
        done.resume(returning: keep ? body : nil)
    }
}
