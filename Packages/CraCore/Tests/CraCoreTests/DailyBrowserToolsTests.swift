import Foundation
import Testing
@testable import CraCore

struct DailyBrowserToolsTests {
    @Test func retryAndDownloadStayInTheirOrigin() {
        let site = TroubleshootingSite("HTTPS://dev.example:8443/test?account=1")!
        #expect(site.address == "dev.example:8443")
        #expect(site == TroubleshootingSite("https://dev.example:8443/another"))
        #expect(site != TroubleshootingSite("https://dev.example/another"))
        #expect(site != TroubleshootingSite("http://dev.example:8443/another"))
        #expect(site.canBypassRules(navigatingTo: "https://dev.example:8443/test", isRetry: true))
        #expect(!site.canBypassRules(navigatingTo: "https://dev.example:8443/test", isRetry: false))
        #expect(!site.canBypassRules(navigatingTo: "https://elsewhere.example/test", isRetry: true))
        #expect(TroubleshootingSite("http://localhost:80") == TroubleshootingSite("http://localhost/"))
        #expect(TroubleshootingSite("chrome://extensions") == nil)
        #expect(TroubleshootingSite("https://person:password@dev.example/") == nil)
        #expect(DownloadMenu.canRedownload("https://dev.example:8443/report.pdf", from: "https://dev.example:8443"))
        #expect(!DownloadMenu.canRedownload("https://cdn.example/report.pdf", from: "https://dev.example:8443"))
        #expect(!DownloadMenu.canRedownload("blob:https://dev.example/file", from: "https://dev.example"))
    }

    @Test func downloadActionsDescribeWhatWillHappen() {
        var row = DownloadList.Live(id: 5, name: "Report.pdf", path: "", started: .distantPast,
                                    received: 12, total: 70, percent: 17, updated: .distantPast)
        #expect(DownloadMenu.primaryAction(for: .live(row), canPause: true, canRedownload: false) == .pause)
        row.paused = true
        #expect(DownloadMenu.primaryAction(for: .live(row), canPause: true, canRedownload: false) == .resume)
        row.paused = false
        row.failed = true
        #expect(DownloadMenu.primaryAction(for: .live(row), canPause: true, canRedownload: false) == nil)
        #expect(DownloadMenu.primaryAction(for: .live(row), canPause: true, canRedownload: true) == .redownload)
        row.failed = false
        #expect(DownloadMenu.primaryAction(for: .live(row), canPause: false, canRedownload: true) == nil)
    }

    @Test func downloadLocationRecoveryKeepsMissingDownloadsInTheLibrary() {
        let file = DownloadList.Entry(id: UUID(), path: "/Downloads/Report.pdf", date: .distantPast)
        #expect(DownloadList.library(entries: [file], live: [], query: "report", includesMissing: true) { _ in false } == [.finished(file)])
        #expect(DownloadList.library(entries: [file], live: [], query: "report") { _ in false }.isEmpty)
        #expect(DownloadMenu.sections(for: .finished(file), canLocate: true) { _ in false } == [[.locate], [.hide]])
    }

    @Test func pictureInPictureNamesTheSourceWithoutIncludingThePageAddress() {
        #expect(PictureInPictureLayout.sourceLabel(address: "https://video.example:8443/private?code=123", space: "Research")
                == L10n.tr("video.example:8443 · Research"))
        #expect(PictureInPictureLayout.sourceLabel(address: "https://video.example/one", space: nil) == "video.example")
    }

    @Test func systemPermissionHelpIsSpecificToRequestedDevices() {
        #expect(PermissionPrompt.systemDenied(kinds: 8, camera: .denied, microphone: .restricted) == nil)
        #expect(PermissionPrompt.systemDenied(kinds: 1, camera: .notAsked, microphone: .restricted) == nil)
        #expect(PermissionPrompt.systemDenied(kinds: 3, camera: .allowed, microphone: .denied) == .microphone)
        #expect(PermissionPrompt.systemDenied(kinds: 3, camera: .restricted, microphone: .allowed) == .camera)
    }
}
