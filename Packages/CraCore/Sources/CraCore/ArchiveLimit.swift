import Foundation

/// How many closed tabs the archive keeps (Library ▸ Archived Tabs, ⇧⌘T, ⌘T). It kept 2,000 and dropped
/// the oldest without a word: one Clear Today on a 5,000-tab Today lost 3,000 of them (GitHub #614).
/// 10,000 is about 4.5 MB of archive.json (≈450 bytes an entry), written off the main thread and
/// read once at launch; a closed tab alone goes to a small file beside it (`ArchiveRecent`).
public enum ArchiveLimit {
    public static let kept = 10_000

    /// Explicitly saved groups have their own lifetime. Leave the newest ordinary entries in their existing order.
    public static func trimmed(_ entries: [ArchivedItem]) -> [ArchivedItem] {
        guard entries.count > kept else { return entries }
        var count = 0
        var removed: [ArchivedItem] = []
        let result = entries.filter { entry in
            if entry.savedForLater { return true }
            count += 1
            if count > kept { removed.append(entry); return false }
            return true
        }
        return ArchiveBatch.preservingLayouts(in: result, from: removed)
    }

    /// How many of the oldest entries go when the archive holds `count`.
    public static func overflow(_ count: Int) -> Int { max(0, count - kept) }
}
