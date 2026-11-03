# Random Round Presets（影子筛选轮次）

## 1. 背景

Anki 的筛选牌组（filtered deck）不是只读视图，而是会临时接管卡片：

- 卡片会被移动到筛选牌组，原牌组和原到期日记录在 `odid` / `odue`；
- 一张卡片同一时刻只能属于一个筛选牌组；
- 建组时后端会自动追加 `-deck:filtered`，所以已经被其它筛选牌组占用的卡片会被静默跳过；
- 重建筛选牌组会先归还目标牌组里的卡片，再重新执行搜索；如果搜索里有 `random()`，顺序会重新打乱。

为了在不修改 Anki 调度器的前提下解决“多个筛选轮次争卡、进度无法恢复”的问题，本项目引入了本地的 **random round preset**（影子预设）。

## 2. 设计原则

1. **Preset 不拥有卡片**。它只是本地保存的“原始搜索 + 可选的剩余卡片 CID + 设置”。
2. **原始搜索是唯一权威定义**。恢复时的 `cid:` 查询只是检查点，不能覆盖原始搜索。
3. **清空 = 保存进度再归还卡片**；重建 = 优先恢复预设，没有检查点再使用原始搜索。
4. **所有筛选牌组懒挂载 preset**。第一次执行空、重建或打开选项页时自动创建，不需要手动导入。
5. **不修改 collection schema，不修改同步协议**。preset 存在本地 SharedPreferences，不参与 AnkiWeb 同步。
6. **冲突处理必须显式确认**。不会静默清空其它筛选牌组。

## 3. 数据模型

`ShadowPreset` 字段：

| 字段 | 含义 |
| --- | --- |
| `id` | 本地预设 ID |
| `name` | 用户可见名称 |
| `search` | 原始筛选搜索，不能是恢复用的 `cid:` 检查点 |
| `reschedule` | 是否按回答更新排期 |
| `deckId` | 对应的真实筛选牌组 ID |
| `remainingCids` | 暂停时保存的剩余卡片 ID 集合 |
| `customDeckName` | 复用已有牌组时保留原牌组名 |

存储在单独的 `shadow_rounds` SharedPreferences 文件中，使用 JSON。它不写入 Anki 数据库，也不参与同步。

`activePresetId` 记录当前活跃的随机轮次，供管理界面显示。

## 4. 行为规范

### 4.1 自动挂载

在以下操作中调用 `ShadowRoundManager.ensurePreset(deckId)`：

- 长按筛选牌组 → Empty；
- 长按筛选牌组 → Rebuild；
- 打开筛选牌组选项页；
- 随机轮次管理页启动/导入。

如果该 deck 已有 preset，则复用；否则从当前筛选牌组配置读取牌组名、搜索和 `reschedule`，创建一个空 preset。

### 4.2 清空（Empty）

`ShadowRoundManager.emptyAndSave()`：

1. 查当前 deck 内所有卡片 ID；
2. 写入 preset 的 `remainingCids`；
3. 调用 `emptyFilteredDeck()` 把卡片归还原牌组；
4. 清理活跃标记。

用户看到的是“先保存，再清空”。

### 4.3 重建（Rebuild）

`ShadowRoundManager.prepareRebuild()` 决定重建来源，优先级如下：

1. **preset 有剩余 CID，且当前 deck 里还有卡**：以当前 deck 的剩余卡为准，同时更新 preset；
2. **preset 有剩余 CID，且当前 deck 为空**：用保存的 CID 恢复；
3. **preset 有原始搜索**：用 `preset.search` 重建；
4. **preset 没有搜索**：回退到当前筛选牌组配置。

关键点：

- 第 3 条保证了“即使 deck 配置曾经被写成 `cid:`，也能按原始搜索做干净重建”；
- 真正的 `cid:` 查询只用于本轮恢复，不会被保存为 preset 搜索；
- 重建时使用随机顺序和 `limit=9999`；
- 两段 filter 会合并为 `(filter1) or (filter2)`，每个 filter 各自的 limit 不再保留。

### 4.4 冲突检测

`ShadowRoundEngine.findConflicts()`：

1. 用目标查询构造“理想匹配”：
   - 加 `deck:filtered`；
   - 排除目标 deck；
   - 排除 suspended / buried；
2. 用 `findCards()` 找出目标本应收到的卡片；
3. 按卡片当前 `did` 分组，只保留当前属于其它筛选牌组的组；
4. 返回组名和卡片数量。

重建前如果存在冲突，会弹出：

```text
有 25 张卡在其它筛选牌组：
  组A 20 张
  组B 5 张
[保存并清空这些组] [仍然重建] [取消]
```

选择“保存并清空”后：

- 对每个占用组执行 `ensurePreset()`；
- 保存该组**整组剩余 CID**，不是只保存重叠卡片；
- 空掉占用组；
- 再重建当前组。

选择“仍然重建”则当前组会缺卡，但不会清空其它组。选择“取消”则什么都不改。

### 4.5 选项页

筛选牌组选项页新增 “Random round preset” 区域：

- 显示 `Saved progress: N cards` 或 `No saved progress`；
- **Clear preset**：只清 `remainingCids`，保留原始搜索和牌组；
- **Start fresh**：把当前表单搜索作为新的原始搜索，清空 CID，按该搜索重新建组；
- 手动点 **Build/Rebuild** 时也会把表单搜索写回 preset，并清掉旧 CID。

### 4.6 原始搜索保护

这是本实现最重要的约束：

- `preset.search` 永远保存原始筛选条件；
- `updateDefinition()` 拒绝把生成出来的 `cid:` 检查点覆盖真实搜索；
- 恢复时 deck 的 `config.search` 会被后端写成 `cid:...`，这是 Anki 建组 API 的限制；
- 选项页检测到当前配置以 `cid:` 开头时，会用 `preset.search` 覆盖表单显示；
- **Start fresh** 会用 `preset.search` 重新建组，从而把 deck 配置写回原始搜索；
- `Clear preset` 只清进度，不删除原始搜索，保证之后仍能干净重建。

## 5. 关键代码

### 5.1 新文件

| 文件 | 作用 |
| --- | --- |
| `AnkiDroid/src/main/java/com/ichi2/anki/shadow/ShadowPreset.kt` | preset 数据模型 |
| `.../shadow/ShadowRoundStore.kt` | 本地 SharedPreferences/JSON 存储 |
| `.../shadow/ShadowRoundEngine.kt` | CID 查询、冲突检测、建组、快照/清空 |
| `.../shadow/ShadowRoundManager.kt` | 自动挂载、重建计划、执行、原始搜索保护 |
| `.../shadow/ShadowRoundUi.kt` | 长按 Rebuild/Empty 的提示与冲突对话框 |
| `.../shadow/RandomRoundsActivity.kt` | preset 管理页（新建、编辑、删除、导入已有筛选牌组） |
| `AnkiDroid/src/main/res/values/strings_shadow.xml` | 文案 |
| `docs/random-round-presets.md` | 本文档 |

### 5.2 修改的现有文件

| 文件 | 改动 |
| --- | --- |
| `AnkiDroid/src/main/AndroidManifest.xml` | 注册 `RandomRoundsActivity` |
| `.../DeckPicker.kt` | 菜单入口 + 长按 Empty/Rebuild 转到 `ShadowRoundUi` |
| `.../StudyOptionsFragment.kt` | 学习页 Rebuild/Empty 转到 `ShadowRoundUi` |
| `.../filtered/FilteredDeckOptionsFragment.kt` | 选项页 preset 区域、清除进度、Start fresh、原始搜索显示 |
| `.../res/layout/fragment_filtered_deck_options.xml` | preset 区域布局 |
| `.../res/menu/deck_picker.xml` | “Random rounds” 菜单项 |

## 6. 构建

Debug：

```bash
./gradlew :AnkiDroid:assembleFullDebug
```

Release（本机用于覆盖安装当前的 `.debug` 包）：

```bash
KEYSTOREPATH=$HOME/.android/debug.keystore \
KEYSTOREPWD=android \
KEYALIAS=androiddebugkey \
KEYPWD=android \
./gradlew :AnkiDroid:assembleFullRelease \
  -PcustomSuffix=.debug \
  -PcustomName="AnkiDroid Shadow" \
  -Pandroid.aapt2FromMavenOverride=/opt/aapt2-qemu/aapt2
```

本机 Android SDK 的 `aidl` / `aapt2` 是 x86_64 二进制，而设备是 aarch64，因此构建时通过 `/opt` 下的 qemu 包装器执行；这不是源码改动，也不进入仓库。

Release 产物使用调试证书签名，包名仍为 `com.ichi2.anki.debug`，因此可以覆盖安装当前的调试版；它不适合作为正式商店发布包。

## 7. 已知限制

- preset 和剩余 CID 是本地状态，不参与同步；换设备不会自动带过去。
- 两段 filter 会被合并为一个 OR 搜索，原始每段 limit 不再保留；新一轮使用 9999 上限。
- 恢复期间 deck 的持久化配置仍然暂时是 `cid:...`；选项页会显示原始搜索，Start fresh 会写回原始搜索。要彻底避免这一点需要修改 Anki 后端的建组接口。
- 如果某个筛选牌组在旧版本中已经被写成 `cid:`，而且当时没有 preset 保留原始搜索，那么原始搜索无法自动恢复，需要手动重新输入一次。
- 本地状态不会参与 Undo；撤销后端清空后，下一次操作以 deck 内实际卡片为准。
- 尚未在真机上做完整的交互回归测试；当前验证包括 Kotlin 编译、release lintVital、APK 打包与签名校验。

## 8. 产物

- Debug：`AnkiDroid-shadow-random-arm64-debug.apk`
- Release：`AnkiDroid-shadow-random-arm64-release.apk`
- 包名：`com.ichi2.anki.debug`
- 签名：调试证书
- 架构：`arm64-v8a`
