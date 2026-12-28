# Cra

在本地仓库根目录执行命令。Mac 默认对齐 Arc，iOS 对齐 Arc Search，保留项目有意采用的差异。AI 只用端侧模型，不新增账号、云服务或数据上报。

## 实现与回归

1. 无需窗口或网页的模型、格式、布局计算和策略放在 `Packages/CraCore`，iOS 专用规则放在 `Packages/CraCore/Sources/CraCore/Mobile/`。跨包 API 用 `public`。CraCore 禁止导入 AppKit、Cocoa、SwiftUI、UIKit、CraEngine。
2. 混合类型的值部分放入 CraCore，平台方法放在 `Sources/Cra` 或 `iOS/Cra` 的扩展中。仅迁移本次涉及的逻辑。Mac 滚动列表和动画用 AppKit/Core Animation，复用 `Design` 与 `ReduceMotion.isOn`。
3. 解码器只读当前文件。跨文件迁移由加载方在解码后传入外部值，参照 `SidebarStore` 调用 `migrateToolbarDefault`。
4. 改持久化时用 `ModelFixtureTests` 验证旧数据能加载并重新保存。保留 `Packages/CraCore/Tests/CraCoreTests/Fixtures/Model/input` 的旧样本。仅当预期行为改变时更新对应的 `recorded` 并说明原因。
5. 代码 PR 前跑 `scripts/test.sh` 和 `scripts/coverage.py --base origin/master`，目标分支不同时替换基线。按[覆盖率规则](docs/testing.md#gates-and-budgets) 判定。性能改动用相同数据和操作对比前后读数。
6. 修 bug 先让回归测试在原实现上失败。issue 和崩溃按[测试规则 8](docs/testing.md#rules) 标记。用 `scripts/promises.py` 检查测试锁。已锁定的测试失败时修实现。仅在新增标记或 Victor 确认改变已发布行为时运行 `scripts/promises.py --update`，核对 `Tests/promises/` 只含预期差异。改变已发布行为须在提交中写明编号和原因。
7. 新功能和问题报告都要有测试，含行为符合预期的报告。决策写 CraCore 测试，应用接入写独立测试或场景，iOS 另写 UI 测试。测不到时提取决策或补 `cra://debug` 读数。只有依赖真实站点、GPU 或人眼的检查才写入 `docs/release-checklist.md` 并在提交中注明。
8. 改页面宿主、页面焦点或活动标签处理时跑 `scripts/scenario.sh web-features`。新增网页能力补 `Tests/web-features.tsv`、场景和页面样本。Swift 通过 `Sources/CraEngine/include/CraEngine.h` 调用引擎。改 `engine/chromium/cra/` 后需重建引擎并设置 `CRA_ENGINE_OUT`，单独重编应用仍会用预编译版本。
9. 界面文案整句用 `L10n.tr`，表项用 `L10n.key`，富文本插槽用 `L10nSlots.at`，复数用 `L10n.plural` 并补 `resources/l10n/en.lproj/Localizable.stringsdict`。本地化常量用计算属性，快捷键用 ⌘F 等符号。非界面字符串不翻译，译文与功能分开提交。

## 定向验证

- 纯逻辑用 `swift test --package-path Packages/CraCore --filter CommandBarScoreTests`，替换为目标套件。无需引擎。`scripts/test.sh core` 还跑脚本检查。
- 从 `scripts/test.sh` 找应用侧命令。存储和导入用 `scripts/test-store.sh`，命令栏索引用 `scripts/test-command-bar-index.sh`，页面生命周期用 `Tests/test-browser-manager.sh`。用 `ManualScheduler` 推进时间，用 `store.flushSaves()` 刷新待写入的数据。新增独立测试脚本按[评审规则](docs/reviewing.md#5-tests) 接入。
- 手测用 `scripts/dev.sh --once` 启动独立的 CraDev。自写驱动脚本时指定临时 `CRA_DATA_DIR` 和 `CRA_COMMAND_FILE`，用模拟数据。向命令文件追加指令，直接打开 `cra://` 会发给已安装的 Cra。
- 跑场景前用 `scripts/build.sh` 将应用改动构建到 `build/Cra.app`，性能预算以 Release 版为准。按 `Tests/scenario-paths.tsv` 和 `Tests/Scenarios/` 选 `scripts/scenario.sh <name>`。按英文按钮名操作时设 `CRA_L10N_LANGUAGE=en`。用 `until-log` 轮询只读状态。查 `build/scenarios/<name>/`，`skipped` 不算通过。
- 绘制或 Arc 导入样本改动跑 `scripts/scenario.sh snapshots`。文案跑 `scripts/l10n.py check`。设置搜索索引用 `scripts/settings-index.py` 生成，加 `--check` 校验。
- iOS 用 `scripts/ios.sh test CraUITests/SpacesHomeTests`，换成受影响的类，全套分两批。完整测试需要 Xcode 和 iOS 平台。

## 仅装 Command Line Tools 时

构建 Mac 应用需 macOS 26 SDK 和匹配版本的[编译后图标](docs/development.md#build)。若编译器找不到 `Testing` 或 `PerfPageTextTests` 类型检查超限，用下列命令定向测试，按需替换过滤条件。

```sh
lib="$(xcode-select -p)/Library/Developer"
swift test --package-path Packages/CraCore --filter 'CommandBarScoreTests|ModelFixtureTests' \
  -Xswiftc -F -Xswiftc "$lib/Frameworks" \
  -Xlinker -rpath -Xlinker "$lib/Frameworks" -Xlinker -rpath -Xlinker "$lib/usr/lib" \
  -Xswiftc -Xfrontend -Xswiftc -solver-scope-threshold=5000000 \
  -Xswiftc -Xfrontend -Xswiftc -solver-memory-threshold=1500000000 \
  -Xswiftc -Xfrontend -Xswiftc -solver-trail-threshold=100000000
```
