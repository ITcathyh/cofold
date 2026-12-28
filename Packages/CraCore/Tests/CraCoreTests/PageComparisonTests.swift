import Foundation
import Testing
@testable import CraCore

struct PageComparisonTests {
    @Test func excludesBeforeReadingAndRejectsLateReplies() throws {
        let first = UUID(), second = UUID(), third = UUID(), unavailable = UUID()
        var comparison = PageComparison(pages: [first: true, second: true, third: true, unavailable: false])
        comparison.exclude(third)
        #expect(comparison.begin(third) == nil)
        #expect(comparison.begin(unavailable) == nil)
        let firstToken = comparison.begin(first), secondToken = comparison.begin(second)
        let a = try #require(firstToken), b = try #require(secondToken)
        #expect(comparison.isReading)
        let page = AskOnPagePrompt.Page(url: "https://fixture.test", title: "Quote", text: "Price: 2 EUR")
        comparison.finish(first, token: b, page: page)
        #expect(comparison.permits(first, token: a))
        comparison.finish(first, token: a, page: page)
        comparison.stop()
        comparison.finish(second, token: b, page: page)
        #expect(comparison.states[first] == .captured(page))
        #expect(comparison.states[second] == .stopped)
        #expect(!comparison.isReading)
        comparison.exclude(first)
        #expect(comparison.states[first] == .excluded)
    }

    @Test func canReadOneNewlyLoadedPageAfterTheFirstBatch() throws {
        let first = UUID(), second = UUID(), late = UUID(), excluded = UUID()
        var comparison = PageComparison(pages: [first: true, second: true, late: true, excluded: true])
        comparison.exclude(excluded)

        #expect(!comparison.canRead([first, excluded]))
        let initial = comparison.beginRead([first, second, excluded])
        #expect(initial.map(\.id) == [first, second])
        #expect(!comparison.canRead([late]))
        let excerpt = AskOnPagePrompt.Page(url: "https://fixture.test", title: "Quote", text: "Price: 2 EUR")
        for request in initial { comparison.finish(request.id, token: request.token, page: excerpt) }
        #expect(!comparison.canRead([first, second, excluded]))
        #expect(comparison.canRead([first, second, late, excluded]))

        let additional = comparison.beginRead([first, second, late, excluded])
        #expect(additional.map(\.id) == [late])
        let request = try #require(additional.first)
        comparison.stop()
        let resumed = try #require(comparison.beginRead([late, excluded]).first)
        #expect(resumed.id == late)
        comparison.finish(request.id, token: request.token, page: nil)
        #expect(comparison.permits(resumed.id, token: resumed.token))
        comparison.finish(resumed.id, token: resumed.token, page: excerpt)
        #expect(comparison.states[first] == .captured(excerpt))
        #expect(comparison.states[second] == .captured(excerpt))
        #expect(comparison.states[late] == .captured(excerpt))
        #expect(comparison.states[excluded] == .excluded)
        #expect(!comparison.canRead([first, second, late, excluded]))
    }

    @Test func comparesLiteralTextWithoutConvertingUnits() {
        #expect(PageComparison.excerpt(for: "Price", in: "Coverage: 7 days\nPrice: 2 EUR") == "Price: 2 EUR")
        #expect(PageComparison.excerpt(for: "price", in: "Price\n$3 per month") == "Price $3 per month")
        #expect(PageComparison.excerpt(for: "价格", in: "价格：人民币三元") == "价格：人民币三元")
        #expect(PageComparison.excerpt(for: "Delivery", in: "Price: 2 EUR") == nil)
        #expect(PageComparison.excerpt(for: " ", in: "Price: 2 EUR") == nil)
    }
}
