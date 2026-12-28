import Foundation
import Testing
import CraCore

struct SidebarImportUndoTests {
    @Test func changedAndMovedRowsAreKept() {
        var parent = SidebarItem.container(.today(spaceID: UUID()))
        let rows = ["a", "b", "c", "d", "e"].map { SidebarItem.tab($0, title: $0, parent: parent.id) }
        parent.children = rows.map(\.id)
        var current = Dictionary(uniqueKeysWithValues: ([parent] + rows).map { ($0.id, $0) })
        let undo = SidebarImportUndo(spaces: [], added: Set(parent.children), items: current)
        current[parent.id]?.children.swapAt(0, 1)
        current[rows[2].id]?.title = "edited"
        current[parent.id]?.children.insert(UUID(), at: 0)
        #expect(undo.removable(in: current, protecting: [rows[3].id]) == [rows[4].id])
    }
}
