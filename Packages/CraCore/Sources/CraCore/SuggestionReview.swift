import Foundation

/// A confirmation belongs to these records, even if another copy arrives and the total stays the same.
public struct SuggestionReview: Equatable {
    public let url: String
    public let profile: UUID?
    public private(set) var archiveIDs = Set<UUID>()
    public private(set) var savedCount = 0
    public private(set) var hasUnattributedRecords = false
    private let history: HistoryEntry?
    private let chromium: Bool

    public var historyCount: Int { history != nil || chromium ? 1 : 0 }
    public var canDelete: Bool { historyCount > 0 || !archiveIDs.isEmpty }

    /// A space can change profiles after a tab is closed. As for routing a restore, the container
    /// identifies the owner first, then the recorded profile. Only legacy entries need the space.
    public static func owner(of entry: ArchivedItem, containers: [TabContainer], spaceProfile: (UUID) -> UUID??) -> String? {
        if let container = TabContainerRule.container(of: entry.item.tab?.containerID, in: containers) {
            return CommandBarProfileScope.key(container.profileID)
        }
        return entry.sourceProfile ?? entry.sourceSpaceID.flatMap(spaceProfile).map(CommandBarProfileScope.key)
    }

    public init(url: String, profile: UUID?, visible: [ArchivedItem], spaceProfile: (UUID) -> UUID??,
                history: HistoryEntry?, chromium: Bool, containers: [TabContainer] = []) {
        self.url = url
        self.profile = profile
        self.chromium = chromium
        let key = CommandBarProfileScope.key(profile)
        self.history = history.flatMap { $0.url == url && $0.profiles?.contains(key) == true ? $0 : nil }
        hasUnattributedRecords = history?.url == url && history?.profiles == nil
        for entry in visible where entry.item.tab?.url == url {
            let owner = Self.owner(of: entry, containers: containers, spaceProfile: spaceProfile)
            guard let owner else { hasUnattributedRecords = true; continue }
            guard owner == key else { continue }
            if entry.savedForLater { savedCount += 1 } else { archiveIDs.insert(entry.id) }
        }
    }
}

public extension RankingData {
    func hiddenURLs(on profile: UUID?) -> Set<String> {
        hiddenSuggestions?[CommandBarProfileScope.key(profile)] ?? []
    }

    mutating func setHidden(_ hidden: Bool, url: String, profile: UUID?) {
        if hidden {
            if hiddenSuggestions == nil { hiddenSuggestions = [:] }
            hiddenSuggestions?[CommandBarProfileScope.key(profile), default: []].insert(url)
        } else {
            unhide([url], profile: profile)
        }
    }

    mutating func unhide(_ urls: Set<String>, profile: UUID?) {
        let key = CommandBarProfileScope.key(profile)
        hiddenSuggestions?[key]?.subtract(urls)
        if hiddenSuggestions?[key]?.isEmpty == true { hiddenSuggestions?[key] = nil }
        if hiddenSuggestions?.isEmpty == true { hiddenSuggestions = nil }
    }

    mutating func unhideAcrossProfiles(_ urls: Set<String>) {
        hiddenSuggestions = hiddenSuggestions?.mapValues { $0.subtracting(urls) }.filter { !$0.value.isEmpty }
        if hiddenSuggestions?.isEmpty == true { hiddenSuggestions = nil }
    }
}
