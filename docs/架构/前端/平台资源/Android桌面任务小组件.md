# Android 桌面任务小组件

> Android Launcher 只展示由 MissionBook 真实排期事实派生的只读快照，不在原生层复制任务状态机。2026-11-23 起外观升级为设备级 v2 配置，桌面渲染与设置内预览共用同一份原生布局计划；2026-12-03 起另有独立的「使用统计」组件，见[使用统计小组件契约 v1](../../../设计/使用统计小组件契约v1.md)。

## 尺寸与视觉

| 入口 | 参考尺寸 | 内容 |
| --- | --- | --- |
| 条 | 2×1（110×40dp，固定） | 日期 / 下一任务 / 剩余数，一行完成 |
| 小 | 2×2（109×109dp，固定） | 平板高度足够时按列表显示 2–3 行；实际 ≤160dp 时一条焦点任务、标题两行 |
| 中 | 4×2（220×109dp，最小 2×2） | 宽行时间—标题+地点—状态，行高按剩余空间摊开，尾部「明日 · N 项」或「另有 N 项」 |
| 大 | 4×4（220×220dp，最小 2×2） | 平板级尺寸两栏：左今日任务、右明日预览 + 今日完成统计；窄尺寸降为单栏；可缩成 2×4 / 4×2 |

- 实际尺寸来自实例的 `OPTION_APPWIDGET_MIN_WIDTH/HEIGHT`（缺失时用 MAX，最后用 provider 声明尺寸），`OPTION_APPWIDGET_SIZES` 只作为可调整范围兜底；不再把尺寸列表第一项当作当前尺寸。
- 信息密度：快照每日最多 20 条并带 `completed` 计数；内容全部展示且有余量时先补「明日 · N 项」，再把行高摊开到 72dp（两栏右栏 120dp）；有隐藏任务时保持紧凑行。

- 色板与 App 同源：浅色外底 `#F7F8F5`、正文面 `#FFFFFF`、行底 `#F0F2EE`、森林绿 `#244D3D`、主/次文字 `#282E2A/#626A64`、细线 `#E0E5DD`；深色外底 `#121513`、正文面 `#1B211D`、行底 `#252B26`、主/次文字 `#E7EBE6/#A2AAA3`、品牌绿 `#A8CFB8`、细线 `#333A34`。柑橘强调面 `#D9F28B` 只用于题头 `+N` chip，文字固定 `onAccent`（浅色 `#282E2A` / 深色 `#12231A`）。阶段语义色：进行中用文字强调色、暂停/待确认/待补材料用 `warn`、已结束/已取消用次文字色。
- 四种样式：**纸页清单**（默认，开放任务行 + 两侧缩进的细分隔线）、**课程卡片**（接近纸白的浅底 + 左侧 3dp 书脊 + 行角 8dp）、**极简**（无行底色条，仅文字与缩进分隔）和 **任务时间轴**（细轨、圆节点、当前时段强调面）。设置页预览图由同一份 `RemoteViews` 生成，避免 Flutter 与桌面各自绘制造成样式漂移。分隔线不贯穿卡片边缘；行底色收至弱对比，避免多块实色造成视觉割裂。平板橱窗门闲置时为低对比发丝线，悬停/聚焦/拖动才加强品牌色，折叠把手改为窄圆角矩形以降低突兀感。样式不重置用户已调数值与信息开关。
- **RemoteViews 视图约束**：布局只能使用 Launcher 支持的视图（FrameLayout/LinearLayout/ImageView/TextView 等）；普通 `<View>` 不被 `AppWidgetHostView` 的 inflate filter 接受，会导致桌面显示「载入窗口小部件时出现问题」。两栏分隔线与所有 previewLayout 的分隔线统一使用 `ImageView`（或带背景的 LinearLayout），不依赖 `View`、ClipDrawable level 等 HyperOS 不可靠能力；24 小时图由 Canvas 位图渲染。
- 详细规范、字段取值域与通道回执见[小组件外观契约 v2](../../../设计/小组件外观契约v2.md)。

## 外观配置

设置入口在「我的 → 设置 → 界面 → 今日任务小组件」，经项目通用 `openDetailPane` 打开详情页（平板右侧分栏、手机全屏，与「关于」「助手设置」一致），页面壳复用 `AppTopBar`/`AppLayout`/`AppSectionCard`/`AppSettingsRow`。全屏详情栏（正文约 744dp）下左侧预览固定（尺寸 2×1/2×2/4×2/4×4 + 明暗/预设快捷项）、右侧表单独立滚动；项目通用普通详情栏（正文约 483–640dp）低于 700dp 阈值时预览置顶可折叠、表单独立滚动；顶栏返回/恢复默认/保存固定，并带详情栏还原按钮。行间隔在 API 31+ 用真实外边距、旧版本并入行内上留白；预览尺寸取该档已有实例的当前尺寸，没有实例才用参考值。

- 一份配置作用于这台设备上的所有实例，按实例真实尺寸适配；不逐实例配置、不做主题下载、任意透明背景或新后台服务。
- 数值与开关只改草稿并刷新预览（`previewAppearance`，合并刷新 + latest-wins），**保存**才写一次偏好；无改动禁用保存，保存成功就地反馈，`partialFailure`/`failed` 显示「已保存，桌面暂未更新」并提供只用缓存重绘。
- 离开编辑器前对未保存修改走确认；加载失败给重试；保存失败保留草稿；无组件也可保存作为将来默认值。Web/Windows 不显示入口、不调用 Android 通道。

## 布局规划器

`TodayWidgetLayoutPlanner` 是不依赖 Android View 的纯 Kotlin 模块，**先计算再构建**：

```text
尺寸(px) + 密度 + 系统 fontScale + 字体度量 + v2 外观 + 快照条目 + 快照状态
  → WidgetPlan（题头/行/尾部/空态/溢出/度量/颜色角色/行版式/书脊/分隔线）
    → RemoteViews 渲染（桌面）
    → TodayWidgetPreviewPayload（设置内预览的同一份回执）
```

- 容量从实际高宽扣外侧留白、按字体度量的题头（下限 24dp，含 `+N` chip 的 4dp 上下内边距）与尾部（下限 20dp）、行高与行间隔；逐个尝试 `n` 取最多可显示行。行触控下限 32dp，只有不减少行数且不隐藏尾部时才补到 48dp。
- 尾部「另有 N 项」按总数计算；尾部会挤掉一行而题头装得下时改用题头 `+N`（chip 宽度含 12dp 内边距）；`n=0` 只保留可点的题头入口。小号或宽高均 ≤160dp 的实例最多一行，中/大取 `min(rowLimit, 容量, 快照条数)`。
- 宽槽（可用宽 ≥220dp 且按字体度量能给标题约 160dp）用时间—任务—状态三槽，否则标题 + 时间/阶段分离的辅助行；`timeMode=range` 放不下先降级为开始时间，再不足优先保留阶段；`showDetails=false` 只留任务名；自选任务不填假时间；不按墙钟重算阶段。分隔线只画在行与行之间，最后一行不再多一条底线。
- 「没有当日快照」（等待同步）与「有快照且零项」（今日暂无任务）是不同空态；空间不够不冒充空日。

## 数据流

```text
MissionService.changes / App 恢复 / 组件首次添加或上海日期轮换
  → TodayWidgetBridge（前台）或 todayWidgetBackgroundMain（无界面引擎）
    → MissionService.findScheduledOn(YYYY-MM-DD)
      → 排期、事件、材料与报告事实 → deriveMissionPhase（含 STOP 后的 reportPending）
    → 只投影今日和明日、至多 20 条/日、id/title/start/end/phase、焦点标记与 completed
      → MethodChannel mission_book/today_widget
        → TodayWidgetProvider.publish
          → AtomicFile(noBackupFilesDir/today-widget-v1.json)
          → 规划器 → RemoteViews 四种 provider（2×1 / 2×2 / 4×2 / 4×4）
```

`findScheduledOn` 仍是唯一排期查询入口；取消任务不进入列表，`closed`/`reportPending` 只作为派生显示文字。外观的读取/保存/预览都是独立通道方法，不触发任务查询、维护或写入。

## 外观持久化与回退

- v2 外观保存在 `noBackupFilesDir/today-widget-appearance-v2.json`（`AtomicFile`），原生是默认值、取值域、持久化和最终回执的权威；未知枚举、非整数、越界、`version≠2` 或缺失 `version` 一律拒绝写入。
- 首次升级时若 v2 文件不存在，读取旧 `SharedPreferences("today_widget_appearance")` 的 `theme/textSize` 迁移：旧「标准」映射默认 12/12/11，旧「大字」映射 15/15/13，主题保留；迁移结果立即写成 v2。文件损坏时使用默认值、标记 `recovered=true` 并重写合法文件；更高版本只读默认、不覆盖。
- 保存与桌面更新是两件事：`setAppearance` 先原子保存，再以同一快照请求重绘，回执用 `noInstances`/`requested`/`partialFailure`/`failed` 区分；`updateAppWidget` 只代表请求已交给系统，不代表 Launcher 已绘制。单个实例异常不影响其它实例。

## 刷新与失败

- 前台任务提交通过 `MissionService.changes` 合并刷新；恢复前台也刷新一次；组件尺寸变化回调按新尺寸重新规划。
- 首次添加某尺寸、缺少今日或明日快照时，由 `JobScheduler` 安排有限时的无界面读取；小组件失败不回滚已提交的任务事务。
- 原生缓存写入受 128 KiB 限制并使用 `AtomicFile`；读取失败显示「等待同步，点按打开」，不把旧日期冒充今天。
- 上海次日零点使用不精确 `AlarmManager`，并响应开机、应用更新、时间/时区变化；不承诺毫秒级刷新。
- 小组件被全部移除时取消轮换闹钟并删除私有快照；快照与外观文件都不进入应用备份。

## 文件地图

| 文件 | 职责 |
| --- | --- |
| [today_widget_bridge.dart](../../../../lib/data/notifications/today_widget_bridge.dart) | Dart 只读快照协议与外观通道转发 |
| [today_widget_appearance.dart](../../../../lib/data/settings/today_widget_appearance.dart) | v2 外观模型、取值域、保存回执与预览 DTO |
| [today_widget_appearance_sheet.dart](../../../../lib/presentation/me/today_widget_appearance_sheet.dart) | 经 `openDetailPane` 打开的通用组件编辑页（`AppTopBar`/`AppLayout`/`AppSectionCard`/`AppSettingsRow`；草稿、保存、重绘、离开守卫） |
| [today_widget_preview.dart](../../../../lib/presentation/me/today_widget_preview.dart) | 展示原生同 renderer 生成的 2×1/2×2/4×2/4×4 预览图与来源信息 |
| [TodayWidgetProvider.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/TodayWidgetProvider.kt) | 四种 `AppWidgetProvider`（Bar/Small/Medium/Large）、RemoteViews 渲染、尺寸解析、原子缓存、日期轮换、通道处理 |
| [TodayWidgetAppearance.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/TodayWidgetAppearance.kt) | v2 外观模型、校验、AtomicFile 持久化、v1 迁移与恢复 |
| [TodayWidgetLayoutPlanner.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/TodayWidgetLayoutPlanner.kt) | 纯布局规划器与预览回执组装（含紧凑尺寸与语义色角色） |
| [MainActivity.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/MainActivity.kt) | 小组件点按意图交给 Flutter 今天页/任务详情 |
| [today_widget.xml](../../../../android/app/src/main/res/layout/today_widget.xml) | 共享卡片容器（题头/行容器/尾部/空态） |
| [today_widget_row.xml](../../../../android/app/src/main/res/layout/today_widget_row.xml) | 上下布局任务行（标题/地点/时间+阶段） |
| [today_widget_row_compact.xml](../../../../android/app/src/main/res/layout/today_widget_row_compact.xml) | 中号、大号三槽任务行 |
| [today_widget_bar.xml](../../../../android/app/src/main/res/layout/today_widget_bar.xml) | 2×1 单行摘要（日期/下一任务/剩余数） |
| [today_widget_two_column.xml](../../../../android/app/src/main/res/layout/today_widget_two_column.xml) | 平板两栏（左今日任务、右明日预览+完成统计；分隔线为 ImageView） |
| [usage_widget.xml](../../../../android/app/src/main/res/layout/usage_widget.xml) | 使用统计单栏容器（亮屏/应用前台/关闭/图表/Top 应用） |
| [usage_widget_two_column.xml](../../../../android/app/src/main/res/layout/usage_widget_two_column.xml) | 使用统计两栏（左指标+Canvas 图表、右 Top 应用；分隔线为 ImageView） |
| [usage_widget_bridge.dart](../../../../lib/data/notifications/usage_widget_bridge.dart) | 使用统计组件的通道与快照发布 |
| [UsageWidgetProvider.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/UsageWidgetProvider.kt) | 使用统计四种 provider（Bar/Small/Medium/Large）、缓存、预览与 JobScheduler 刷新 |
| [UsageChartRenderer.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/UsageChartRenderer.kt) | 24 小时分布 Canvas 位图与柱形几何 |
| [UsageWidgetPlanner.kt](../../../../android/app/src/main/kotlin/chat/liuxin/mission_book/UsageWidgetPlanner.kt) | 使用统计纯排版规划器 |

## 自动化与验收边界

- JVM 单测：`cd android && ./gradlew :app:testDebugUnitTest --offline --tests 'chat.liuxin.mission_book.TodayWidget*'`（规划器 37 项 + 外观 19 项，覆盖 2×1 摘要、容量与行高摊开、明日补位、两栏组合、宽行地点、语义色、迁移与非法拒绝）；使用统计另有规划器 20、外观 4、UsageEventRules 6。
- Flutter：`flutter test test/presentation/today_widget_appearance_test.dart test/data/today_widget_bridge_test.dart`（模型/回执/预览/守卫/非 Android 入口）；设置页重构后定向页面/组件/分层/设计 token 112 项通过。
- 已在 Xiaomi 25053RP5CC（Android 17 / density 400）安装 0.2.32 实测：今日任务 4×3 两栏/行高正常、无「载入窗口小部件时出现问题」；使用统计 2×2 的亮屏/应用前台/屏幕关闭与 Canvas 24h 柱形正常；设置页在右侧详情栏与全屏详情栏下均能打开，全屏栏左预览/右表单正常。
- 未验收：2×1/4×4 与其它中间 resize 的真实桌面实例（HyperOS 选择器无法由 intent 自动添加）；深色/大字、冷启动点按、日期跨夜、组件移除与重加、选择器 `previewLayout` 的实际呈现。APK 构建成功与 JVM/Flutter 测试不能替代这些验证。

## 地点展示

Dart 快照的每个 row 可带 `location`。Android 解析为 `Row.location` 和 `WidgetItem.locationText`，有地点时使用 stacked 行增加一行带省略号的地点文字；无地点隐藏该行。地点纳入无障碍摘要和预览 payload，不写回任务库。
