# Contributing to Cofold

Use [Cofold issues](https://github.com/ITcathyh/cofold/issues/new/choose) for bugs
and feature requests. Include the platform, build or commit, and steps to reproduce.
For sensitive reports, follow [SECURITY.md](SECURITY.md).

## Getting set up

Follow the [Mac build instructions](README.md#build-for-mac). To work alongside
an installed Cra, use `scripts/dev.sh` for a development app with its own profile.
See [iOS development](docs/ios.md) for the iPhone target.

## Sending a change

1. Branch from `master` and describe the problem your change solves.
2. Add a regression test for a fix. See [testing](docs/testing.md) and
   [development](docs/development.md) for the relevant suites and scenarios.
3. Run `scripts/test.sh` and `scripts/coverage.py --base origin/master`. Include
   the results with your pull request. For a visual change, include a screenshot.
   For a performance change, use the same data and actions for both measurements.

Cofold is an independent fork. Contributions here do not require the upstream
[Cra contributor agreement](docs/upstream/CLA.md). See the [MIT license](LICENSE),
[governance](GOVERNANCE.md) and [code of conduct](CODE_OF_CONDUCT.md).

## Translating Cra

Cofold retains Cra’s localization keys and build tools. Use these steps to preview
a translation in a local build.

1. `scripts/l10n.py update <code>` (for example `ru`, `zh-Hans`, `pt-BR`) makes or fills
   `resources/l10n/<code>.lproj/Localizable.strings`: every string still to translate, commented out, with the file
   it comes from. Translate a line by writing the value and removing the `//`:

   ```
   "Close Tab" = "Закрыть вкладку";
   "Switch to %@" = "Перейти в %@";
   "%@ in %@" = "%2$@ в %1$@";
   ```

   English is the key. `%@` is a value Cra fills in (a name, a number); keep each one, and number them (`%1$@`,
   `%2$@`) to change their order. `"trigger.<command id>" = "words";` adds words the command bar finds that command
   by, as Arc's "little arc" finds Little Arc.
   The live folders' texts and macOS's and iOS's permission prompts ("Cra would like to access the camera") are in the same file.
2. Counted text ("1 tab", "5 tabs") goes in `Localizable.stringsdict`, with your language's forms (one, few, many,
   other). Copy an entry from `resources/l10n/en.lproj/Localizable.stringsdict` and translate its forms.
3. See it in Cra before it ships: every Cra carries the languages that don't ship yet too.
   `defaults write dk.kildahl.cra CraPreviewLanguage <code>` and a restart show yours (`defaults delete
   dk.kildahl.cra CraPreviewLanguage` goes back); a Cra you built (`scripts/build.sh`) shows your latest file, or
   run it with `CRA_L10N_LANGUAGE=<code>` for one run.
   `CRA_PSEUDO_L10N=1` shows every translated string accented, longer and in [brackets]: text cut short or left
   in plain English shows up at a glance.
4. `scripts/l10n.py check` (part of `scripts/test.sh`) catches a value that drops a `%@` or a broken file, and
   `scripts/l10n.py status <code>` says how far the language is on the Mac and the iPhone. Send it as a pull request.

For code: text a person reads goes through `L10n.tr("…")` (CraCore's `L10n`), counted text through
`L10n.plural("%lld …", n)` with its English forms in `resources/l10n/en.lproj/Localizable.stringsdict`. Settings rows
written with the Settings kit are found and translated by themselves.

## Upstream automation

GitHub Actions is disabled for this repository. The included Cra workflows explain
some references in the source and tests. In Cra, `/take` and `/drop` manage issue
assignments. A draft quiet for 3 days can be closed by `scripts/draft-housekeeping.py`.
An idea marked as shipped is closed once it's 14 days old, and so is one still under
4 upvotes by then. These automations do not run on Cofold.
