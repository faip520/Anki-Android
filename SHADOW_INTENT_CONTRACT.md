# Shadow / 外部意图行为契约

这是合并上游代码前冻结的产品契约。上游合并后，这些行为不能因为 UI、Collection API 或 AndroidX 改动而被无意改变。

## 通用原则

1. 意图模块只负责顺序、批次和打开 Reviewer。
2. 意图不直接读取重建前后的卡片数量。
3. 意图只调用 Shadow 的高层准备接口：
   - `prepareFilteredDeckForReview`
   - `prepareNormalDeckForReview`
   - `prepareDeckForReview`
   - `hasCards`
4. 意图不调用 `ShadowRoundEngine`，不调用 `prepareRebuild` / `executeRebuild`。
5. `remainingCids` 是实时待复习集合：
   - 进入时按它准备/恢复；
   - 每答一张异步移除；
   - 最后一张答完自然变空；
   - 不再依赖“1 张变 0 张时清空”的特殊逻辑。
6. 筛选卡组进入前检测普通卡组和其他筛选卡组占用的待复习卡。
7. 冲突提示只有一个「我知道了」：
   - 点击后保存并清空相关筛选卡组；
   - 普通卡组只收回卡片，不删除卡组。
8. 用户中途退出时不自动进入下一阶段。
9. 空卡组可跳过；下次轮到它时仍要再次尝试准备。

## 意图顺序

| sequence | 契约 |
|---|---|
| `leave_every_then_daily` | 离开每次 3 张 → 离开每日 1 张，无限循环；不按天重置 |
| `arrive_home` | 家人everyday 3 张 → 家人 1 张循环；不包含离开 |
| `lunch_malin` | 佛法第一个筛选子卡组 3 张 → 马林思维 1 张循环 |
| `board_common_sense` | Common Sense 第一个筛选子卡组 3 张 → 普通 Common Sense 1 张循环 |
| `dinner_computer_common` | Computer Common 1 张 ↔ 算法Hot100 1 张 |
| `morning` | 2 张 Everyday → 2 张 everyday（乱序）→ 1 张 佛法everyday → 2 张 生死 → 全部 早起routine |
| `meditation` | 入定核心 3 张 → 入定 1 张循环 |
| `bedtime` | 睡前 → 心经 |
| `mixed_decks_cycle` | 每个卡组一张，循环到用户退出 |
| `alight_composition` | 准备构图后完整复习 |

## 准备与重建时机

- 每个卡组在一次意图运行中最多准备一次，在该卡组首次使用时执行。
- 首次准备负责收回被其他卡组占用的卡，并接着 `remainingCids` 保存进度。
- 同一轮循环、批次切换、单卡切换都不再重建。
- 本次运行中卡组没有可复习卡时，标记为本次不可用，后续跳过。
- 下次重新进入意图时创建新的准备状态，重新准备/重建并接着保存进度。
- 这样用户能感知“本次复习完了”，不会被自动重建拉回无限循环。

## 固定卡组名

- 离开每次：`🎉生活相关::离开每次`
- 离开每日：`🎉生活相关::离开每日`
- 家人everyday：`🎉生活相关::家人everyday`
- 家人：`🎉生活相关::家人`
- 马林思维：`💗佛法::马林思维`
- 构图：`💗摄影::构图`
- 算法Hot100：`算法Hot100`（没有 `算法::` 前缀）
- 早起routine：`🎉生活相关::早起routine`

## 合并上游前后的检查

1. `ShadowContractTest` 必须通过。
2. 意图包不得重新出现 `ShadowRoundEngine`、`cardCount`、`prepareRebuild`、`executeRebuild`。
3. `ShadowRoundManager` 的低层重建方法必须保持 private。
4. 合并后逐项手动验证：
   - 筛选卡组有保存进度但当前为空，点击能恢复；
   - 普通/筛选卡组冲突弹框只有一个按钮；
   - 各意图的顺序和批次；
   - 新建卡片桌面快捷方式；
   - 编辑器清理工具。

## 合并流程

- 当前基线：`pre-upstream-merge-alpha66` / `backup/feature-shadow-round-alpha66`
- 先跑测试，再在上游分支上解决冲突。
- 测试失败时修改合并结果，不要弱化契约测试。

## 意图说明同步

每次修改意图顺序、数量或卡组名，必须同步更新：

1. `ShadowSequenceCatalog` 的卡组、批次和顺序常量
2. `ShadowIntentActivity` 的实际流程
3. `values/strings_shadow.xml` 与 `values-zh-rCN/strings_shadow.xml` 的说明
4. `ShadowIntentDocumentationTest`

`ShadowIntentDocumentationTest` 会检查所有 sequence 都有中英文标题和正文，并检查说明中的卡组名与 catalog 一致。只改代码不改说明时，测试会失败。

## 动态意图编排

意图不再写死在 Activity 的 when 分支中，而是由 `ShadowIntentSpec` 描述：

- `sequence`：外部调用 ID
- `title`：显示名称
- `repeat`：只跑一轮，或循环到所有卡组都不可用
- `steps`：按配置顺序执行；固定牌组保存 `deckId`，动态引用保存 `parentDeckId + dynamicKind`；页面按 ID 显示当前名称；每轮张数 + `forceFullRebuild`；`0` 表示整组复习一次
- 每个卡组填 1 张并开启循环，就等价于原来的“交叉循环”；不再单独提供交叉模式
- `forceFullRebuild=true`：本次进入意图后首次轮到该牌组时，用原始搜索完整重建筛选卡组；普通卡组忽略该选项
- 动态卡组引用：
  - `@first_child:父卡组`：父卡组下第一个直接子卡组
  - `@first_filtered_child:父卡组`：父卡组下第一个直接筛选子卡组
  - 编辑页选择动态项时会显示当前解析到的实际卡组

`ShadowIntentDefaults` 保存现有 10 个意图的默认配置，`ShadowIntentStore` 保存用户编排。
`ShadowIntentActivity` 统一用 `startConfiguredSequence` 执行所有配置，不再按 sequence 写死分支。

## 失效进度回退

`remainingCids` 是唯一持久化的实时进度。准备时的 `toBuild = remainingCids ∪ 当前实际卡` 只是临时集合，不持久化。

如果按 `toBuild` 重建后为 0，但预设的原始搜索非空：

1. 用原始搜索条件重新构建筛选卡组
2. 把实际结果写回 `remainingCids`
3. 继续本次复习

该逻辑在 `ShadowRoundManager.prepareDeckForReview` 中统一实现，所有意图共用。

## 固定牌组 ID

固定牌组在配置中保存 `deckId`，动态引用保存父卡组 `parentDeckId` 和规则类型。牌组改名后，执行仍指向同一牌组，编排页会重新查询并显示新名称。

旧配置里的名称会在打开编排页或首次执行时迁移为 `deckId`。

每个意图卡片都有“测试”按钮，会以该 sequence 主动启动一次意图。
