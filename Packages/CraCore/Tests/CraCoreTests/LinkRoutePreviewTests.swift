import Foundation
import Testing
@testable import CraCore

struct LinkRoutePreviewTests {
    @Test func allMatchesUseTheSamePriorityAsActualOpening() throws {
        let work = UUID(), personal = UUID()
        let project = LinkRoute(text: "github.com/acme/", destination: .space(work))
        let host = LinkRoute(match: .host, text: "unused.test", destination: .space(personal), additionalTexts: ["github.com"])
        var settings = AppSettings()
        settings.linkRoutes = [LinkRoute(text: "elsewhere.test"), project, host]

        let value = try #require(settings.previewLinkRoute(" github.com/acme/app/issues/42 "))
        #expect(value.matches.map(\.priority) == [2, 3])
        #expect(value.matches.map(\.route.id) == [project.id, host.id])
        #expect(value.destination == settings.destination(forExternalURL: value.url))
        #expect(value.destination == .space(work))

        settings.linkRoutes = LinkRouteList.moved(settings.linkRoutes, id: host.id, to: 0)
        #expect(settings.previewLinkRoute(value.url)?.destination == .space(personal))
        #expect(settings.previewLinkRoute("another.test")?.destination == settings.defaultLinkDestination)
        #expect(settings.previewLinkRoute("file:///secrets") == nil)
        #expect(settings.previewLinkRoute("search terms") == nil)
    }

    @Test func redirectStaysInThePreviewedLoginContext() {
        let current = UUID(), routed = UUID()
        let routes = [LinkRoute(text: "work.test", destination: .space(routed))]
        func redirect(changesLogin: Bool, state: inout LinkRedirectState) -> LinkRedirectDecision {
            LinkRedirectRouting.decision(for: "https://work.test", currentSpaceID: current, isStandalone: false,
                                         isPinnedOrFavorite: false, inSplit: false, isInFront: true, state: &state,
                                         routes: routes, spaceAvailable: { $0 == routed },
                                         changesLoginContext: { _ in changesLogin }, now: Date())
        }
        var previewed = LinkRedirectState(keepsLoginContext: true)
        #expect(redirect(changesLogin: true, state: &previewed) == .none)
        #expect(!previewed.isTransient)
        var sameLogin = LinkRedirectState(keepsLoginContext: true)
        #expect(redirect(changesLogin: false, state: &sameLogin) == .moveTab(toSpace: routed, follow: true))
        var pagePopup = LinkRedirectState()
        #expect(redirect(changesLogin: true, state: &pagePopup) == .moveTab(toSpace: routed, follow: true))
    }

    @Test func archiveRouteNeedsConsentWhenItWouldUseAnotherIdentity() {
        #expect(ArchiveRouteSafety.disposition(originalAvailable: true, sourceProfile: "home",
                                               targetProfile: "home", containerLost: false) == .restore)
        #expect(ArchiveRouteSafety.disposition(originalAvailable: true, sourceProfile: "home",
                                               targetProfile: "work", containerLost: false) == .copy)
        #expect(ArchiveRouteSafety.disposition(originalAvailable: true, sourceProfile: "home",
                                               targetProfile: "home", containerLost: true) == .copy)
        #expect(ArchiveRouteSafety.disposition(originalAvailable: false, sourceProfile: "home",
                                               targetProfile: "home", containerLost: false) == .copy)
    }
}
