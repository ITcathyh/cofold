import Foundation

/// A web origin for actions that must not follow a page into another site.
public struct TroubleshootingSite: Equatable, Sendable {
    private let scheme: String
    private let host: String
    private let port: Int

    public init?(_ address: String) {
        guard let url = URLComponents(string: address), let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https", let host = url.host?.lowercased(),
              !host.isEmpty, url.user == nil, url.password == nil else { return nil }
        self.scheme = scheme
        self.host = host
        port = url.port ?? (scheme == "https" ? 443 : 80)
    }

    public var address: String {
        let displayHost = host.contains(":") && !host.hasPrefix("[") ? "[\(host)]" : host
        return port == (scheme == "https" ? 443 : 80) ? displayHost : "\(displayHost):\(port)"
    }

    public func canBypassRules(navigatingTo address: String, isRetry: Bool) -> Bool {
        isRetry && Self(address) == self
    }
}
