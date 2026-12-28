import Foundation

// Engine boundaries needed by production download history/destination code; no Chromium runs.
public enum CraDownloadControl: Int { case pause, resume, cancel }
open class CraBrowser: NSObject {
    public var isClosed = false
    public var isAgent = false
    public var isIncognito = false
    public var currentURL = "about:blank"

    public func evaluate(inIsolatedWorld world: String, params: String, completion: @escaping (String?, String?) -> Void) {
        completion(nil, "The download harness does not evaluate page scripts")
    }
}

public final class CraEngineRuntime: NSObject {
    /// The handlers the app installed, so a test can ask them as Chromium would.
    nonisolated(unsafe) public static var destinationHandler: ((String?, String, @escaping (String?) -> Void) -> Void)?
    nonisolated(unsafe) public static var saveAsDestinationHandler: ((String?, String, Bool, @escaping (String?) -> Void) -> Void)?
    @objc public static func setDownloadDestinationHandler(_ handler: @escaping (String?, String, @escaping (String?) -> Void) -> Void) {
        destinationHandler = handler
    }
    @objc public static func setSaveAsDownloadDestinationHandler(_ handler: @escaping (String?, String, Bool, @escaping (String?) -> Void) -> Void) {
        saveAsDestinationHandler = handler
    }
    public static func controlDownload(_ id: UInt32, action: CraDownloadControl) -> Bool { false }
}
