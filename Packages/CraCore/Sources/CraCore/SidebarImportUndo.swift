import Foundation

/// A single import's additions. The snapshots live only in the import window.
public struct SidebarImportUndo {
    public let spaces: [Space]
    public let items: [UUID: SidebarItem]
    private let siblings: [UUID: [UUID]]

    public init(spaces: [Space], added: Set<UUID>, items: [UUID: SidebarItem]) {
        self.spaces = spaces
        self.items = items.filter { added.contains($0.key) }
        let parents = Set(self.items.values.compactMap(\.parentID))
        siblings = Dictionary(uniqueKeysWithValues: parents.map { ($0, items[$0]?.children ?? []) })
    }

    /// New children, moved rows and subsequent edits survive. A split is indivisible:
    /// taking even one of its unchanged panes would change the edited layout.
    public func removable(in current: [UUID: SidebarItem], protecting: Set<UUID>) -> Set<UUID> {
        var keep = protecting
        for (parent, before) in siblings {
            let after = current[parent]?.children ?? []
            let old = Set(before), now = Set(after)
            let left = before.filter(now.contains), right = after.filter(old.contains)
            for (a, b) in zip(left, right) where a != b { keep.insert(a); keep.insert(b) }
        }
        var remove = Set<UUID>()
        func visit(_ original: SidebarItem) {
            guard let item = current[original.id], item.parentID == original.parentID,
                  !keep.contains(item.id) else { return }
            if item.isSplit {
                guard item == original, item.children.allSatisfy({
                    items[$0] != nil && items[$0] == current[$0] && !keep.contains($0)
                }) else { return }
                remove.formUnion(item.children)
            } else if item.isFolder {
                for child in original.children.compactMap({ items[$0] }) { visit(child) }
            }
            if item == original && item.children.allSatisfy(remove.contains) { remove.insert(item.id) }
        }
        for item in items.values where item.parentID.flatMap({ items[$0] }) == nil { visit(item) }
        return remove
    }
}
