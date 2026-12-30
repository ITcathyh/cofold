<h1 align="center">
  <img src="brand/cra-segments.svg" width="42" alt="" align="absmiddle">
  Cofold · 折页
</h1>

<p align="center">
  <strong>Follow links. Keep your place.</strong><br>
  A native Mac browser that opens links alongside the page you’re reading.
</p>

<p align="center">
  <a href="#build-for-mac"><strong>Build</strong></a> &nbsp;·&nbsp;
  <a href="#import"><strong>Import</strong></a> &nbsp;·&nbsp;
  <a href="#shortcuts"><strong>Shortcuts</strong></a> &nbsp;·&nbsp;
  <a href="#development"><strong>Code</strong></a>
</p>

<p align="center">
  <img src="docs/assets/cra-preview.svg" width="100%" alt="Illustration of Cofold keeping a travel guide on the left while links to Mt. Fuji, Kyoto and Tokyo open in the same preview pane on the right.">
</p>

**Try it with search results.** Choose **View ▸ Preview Left Links on the Right**.
Click through the results while the list stays in view. **Keep This Page** saves a
result in a tab group with the original list.

## Build for Mac

Cofold runs on **macOS 14+**. On Apple silicon, build from source with **Xcode 26+**.

```sh
git clone https://github.com/ITcathyh/cofold.git
cd cofold
scripts/build.sh
scripts/run.sh
```

The first build downloads the [Chromium engine](scripts/fetch-engine.sh) from
[Cra](https://github.com/crabrowser/cra) and [Sparkle](scripts/fetch-sparkle.sh).
Local builds leave automatic updates, daily check-ins, usage reports and crash uploads off.

> **Using Cra already?** Cofold is an independent fork of Cra. It retains the
> `build/Cra.app` filename, bundle identifier, and `~/Library/Application Support/Cra`
> profile. To try it with separate data, run `scripts/dev.sh --once` instead of
> `scripts/run.sh`. Some menus and developer tools still use the name Cra.

<details>
<summary><strong>Command Line Tools, Intel Macs and local engine builds</strong></summary>

- **Command Line Tools only.** With the macOS 26 SDK, the build can reuse the compiled icons from a matching `/Applications/Cra.app`. To use another copy, set `CRA_ICON_RESOURCES` to its `Contents/Resources` directory.
- **Intel.** Run `CRA_ARCH=x86_64 scripts/build.sh` on Apple silicon to produce `build/x86_64/Cra.app`.
- **Local engine.** If you [build Chromium](scripts/build-chromium.sh) yourself, set `CRA_ENGINE_OUT` to the output directory containing the engine’s `Cra.app` before running `scripts/build.sh`.

</details>

## Pick up where you left off

- **Give each project a Space.** Pin the pages you return to. Pins remember their original address, while temporary tabs in Today can archive themselves.
- **Read two pages together.** Put a document and its references in Split View. Switch panes with <kbd>⌃⌘←</kbd> and <kbd>⌃⌘→</kbd>.
- **Save a passage with its source.** Highlight text and choose **Edit ▸ Add Selection to Easel…**. The quote keeps a link back to the page.
- **Bring back a whole group.** After closing a tab group, press <kbd>⇧⌘T</kbd> to restore the tabs in order, with the same page selected. For a single page, use **Archive ▸ View Archive…**.

Press <kbd>⌘T</kbd> to search tabs, history and commands. Try **New Boost** to restyle a site,
**Manage Extensions** for Chrome extensions or **Edit Ad Block Filters** to adjust what Cofold blocks.

## Import

On first launch, or later from the app menu under **Import from Arc or Dia…**, choose a browser and review
where each Space will go. If you already have a Space called *Work*, you can keep the incoming
one separate or merge just the new links into *Work*.

<details>
<summary><strong>What carries over from each browser?</strong></summary>

| Source | What Cofold can import |
| --- | --- |
| Arc | Spaces, pins, folders, favorites, splits, archive, passwords and sign-ins |
| Dia, Chrome, Brave, Edge, Opera, Opera GX, Vivaldi, Chromium, Helium | Tabs, bookmarks, history, passwords, sign-ins and extensions |
| Firefox, Zen | Open tabs, bookmarks and history. Zen also brings Spaces, Essentials and pins. |
| Safari | Bookmarks, history and passwords from **File ▸ Export Browsing Data** |
| Yab, Ardia, Phi, Crest | Spaces, pins, folders, favorites, sign-ins and extensions. Ardia, Phi and Crest also support passwords. Crest includes open and archived tabs. |
| Bookmarks HTML file | Bookmarks exported by another browser |

</details>

Check a pin and a split before you finish. **Undo last sidebar import…** removes unchanged
sidebar additions. It leaves edited items, history, passwords and sign-ins in place.

## Shortcuts

| Action | Keys |
| --- | --- |
| Open the command bar / edit the current address | <kbd>⌘T</kbd> / <kbd>⌘L</kbd> |
| Pin or unpin a tab | <kbd>⌘D</kbd> |
| Show or hide the sidebar | <kbd>⌘S</kbd> |
| Switch Spaces | <kbd>⌃1</kbd> … <kbd>⌃9</kbd> |
| Add a split / close the current pane | <kbd>⌃⇧=</kbd> / <kbd>⌃⇧−</kbd> |
| Close a tab / reopen the last closed tab or group | <kbd>⌘W</kbd> / <kbd>⇧⌘T</kbd> |

<details>
<summary><strong>More shortcuts and custom bindings</strong></summary>

| Action | Keys |
| --- | --- |
| Jump to a tab / jump to the last tab | <kbd>⌘1</kbd> … <kbd>⌘8</kbd> / <kbd>⌘9</kbd> |
| Switch to a recent tab | <kbd>⌃Tab</kbd> |
| Open a Little Window / an incognito window | <kbd>⌥⌘N</kbd> / <kbd>⇧⌘N</kbd> |
| Copy the current URL | <kbd>⇧⌘C</kbd> |
| Clear Today | <kbd>⇧⌘K</kbd> |
| Open the Library / view history | <kbd>⇧⌘L</kbd> / <kbd>⌘Y</kbd> |
| Toggle Developer Mode / open DevTools | <kbd>⌃D</kbd> / <kbd>⌥⌘I</kbd> |

Change the [defaults](Sources/Cra/App/KeyBindings.swift) in **Settings ▸ Shortcuts**.
Under **Pinned Tabs & Favorites**, select a tab and press a combination with ⌘ or ⌃.
The shortcut follows the tab when you rename it or move it. Use ⌘ or ⌃⌥ to jump while typing.

</details>

## Development

The Mac app uses Swift, AppKit and SwiftUI. Start with the [sidebar](Sources/Cra/UI/Sidebar),
[command bar](Sources/Cra/UI/CommandBar) or [Chromium bridge](engine/chromium/cra).
The Mac and [iOS](iOS/Cra) apps share [CraCore](Packages/CraCore), which handles tab groups,
imports and layout. Its test suite uses Xcode's icon compiler, so it needs the full Xcode installation.

```sh
swift test --package-path Packages/CraCore
```

The [link preview](Tests/Scenarios/continuous-comparison.scenario) and
[group recovery](Tests/Scenarios/link-group-reopen.scenario) tests open `build/Cra.app` with
temporary profiles. Run them in English so the tests can find the dialog buttons by name.

```sh
CRA_L10N_LANGUAGE=en scripts/scenario.sh continuous-comparison
CRA_L10N_LANGUAGE=en scripts/scenario.sh link-group-reopen
```

Use `scripts/dev.sh` to rebuild and relaunch CraDev on save.
With the iOS platform installed in Xcode, `scripts/ios.sh build` builds the app for the iOS Simulator.

## Android

The Android product lives in [`android/`](android/). It is a native Android browser host that keeps tabs,
Spaces, archive, history, private tabs, downloads, sharing and local tracker blocking on the device. Android uses
the platform WebView because the Mac Chromium bridge is AppKit-specific. Build it on the 49 development machine as
described in [`android/README.md`](android/README.md).

## License

Cofold builds on [Cra](https://github.com/crabrowser/cra) by Victor Kildahl and
its contributors. The original [MIT license and copyright notice](LICENSE) are
preserved. Arc is a trademark of The Browser Company.
