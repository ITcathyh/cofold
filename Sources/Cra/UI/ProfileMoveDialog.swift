import AppKit

/// Every move of tabs to a space that a person makes goes through here (#2320): Move to ▸, the command bar, a drop, a
/// shortcut. Arc asks first when the space is on another profile (CraCore ProfileMove). An agent's moves and Air Traffic
/// Control's don't: nobody may be there to answer.
@MainActor
enum ProfileMoveDialog {
    /// Arc's own key for "Don’t ask again".
    static let bypassKey = "shouldBypassConfirmInterProfileMoveDialog"

    /// Runs `move` at once when `ids` stay in their profile in the space `sid`, else once the person agrees. Cancel leaves
    /// everything as it was, "Don’t ask again" too.
    static func ask(_ ids: [UUID], toSpace sid: UUID, in store: SidebarStore, over window: NSWindow?, move: @escaping @MainActor () -> Void) {
        guard let space = store.space(sid) else { return }
        let profile = space.profileID
        let unavailable = store.isLocked(space: sid) || (profile != nil && store.profile(profile) == nil)
        if unavailable {
            let parent = window ?? AppDialog.parentWindow
            let message = store.isLocked(space: sid) ? L10n.tr("Unlock the destination space to move these tabs.")
                : L10n.tr("The destination profile is unavailable.")
            if let parent { AppDialog(title: L10n.tr("Tabs Kept in Original Space"), message: message).present(over: parent) { _ in } }
            return
        }
        guard let question = store.profileMove(ids, toSpace: sid), !UserDefaults.standard.bool(forKey: bypassKey) else { return move() }
        guard let window = window ?? AppDialog.parentWindow else { return }
        let name = store.profileName(profile)
        let message = question.message + "\n\n" + L10n.tr("Destination profile: \(name). Press ⌥↩ to move or Esc to keep the original page.")
        let dialog = AppDialog(title: question.title, message: message, actions: [DialogAction(question.confirm), .cancel],
                               suppressionTitle: L10n.tr("Don’t ask again"), needsClick: true, strong: question.space)
        dialog.firstButtonKey = { event in
            [36, 76].contains(event.keyCode) && event.modifierFlags.intersection(.deviceIndependentFlagsMask) == .option
        }
        CraLog.note("profile move: asks, \(question.several ? "tabs" : "tab")")
        dialog.present(over: window) { [weak dialog] response in
            guard response == .alertFirstButtonReturn, let now = store.space(sid), now.profileID == profile,
                  !store.isLocked(space: sid), profile == nil || store.profile(profile) != nil,
                  store.profileMove(ids, toSpace: sid) == question else { return }
            if dialog?.isSuppressed == true { UserDefaults.standard.set(true, forKey: bypassKey) }
            move()
        }
    }
}
