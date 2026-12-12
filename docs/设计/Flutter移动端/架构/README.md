# MissionBook 架构

> App 装配共享数据库，应用服务组织操作，仓储在事务中重读并保存事实，页面从事实派生状态。

## 模块导航

先读[术语](术语.md)，再按功能域定位。本文以源码为依据，实现与验收分别记录。2026-11-13 本机接续完善记忆/Agent，新增记忆版本派生失效、四类工具及核对通知清理、读取降级提示、整句别名召回、派生缓存和 16 KiB 工具结果上限。当前实现及历史交接范围见[长期记忆](前端/助手与总结/长期记忆.md)，验证见[本机复验](../审查/2026-11-13-长期记忆本机复验.md)。

| 领域 | 模块 | 职责 |
| --- | --- | --- |
| 设计 | [全局样式](设计/全局样式/README.md) | 主题、动效、共享反馈与[独立布局模块](设计/全局样式/README.md#主题与布局边界) |
| 前端 | [任务与材料](前端/任务与材料/README.md) | 命令、查询、记录独立维护、材料快照、执行报告 |
| 前端 | [目标计划导入](前端/目标计划导入/README.md) | 课标 JSON 协议校验、独立暂存、预览确认与万级任务原子导入 |
| 前端 | [助手与总结](前端/助手与总结/README.md) | 会话、工具确认、总结偏好及范围 |
| 前端 | [数据备份与恢复](前端/数据备份与恢复/README.md) | 一致快照、隔离校验、原子替换与工作区重建 |
| 前端 | [平台资源](前端/平台资源/README.md) | 相机、离线语音、Android 首次权限引导、常驻通知与超级岛计时 |
| Web | [MissionBook 官网](官网/README.md) | 独立 Vite + Vue 3 + TypeScript 产品介绍站点；不接入 Flutter 客户端数据 |

横切入口：[术语](术语.md) · [调用与失败恢复关系](调用与失败恢复关系.md) · [长期记忆](前端/助手与总结/长期记忆.md)。领域细节见[调度与执行事务](前端/任务与材料/调度与执行事务.md)、[执行工具与会话提交](前端/助手与总结/执行工具与会话提交.md)、[提醒恢复与资源释放](前端/平台资源/提醒恢复与资源释放.md)。

文档按功能域组织，代码链接使用相对路径；单篇不超过 500 行。源码重命名或职责变化时同步更新模块入口、术语与导航。历史设计见[归档](../README.md)。

## 规划入口（尚未实现）

[后端与云端能力设计](../设计/后端与云端能力设计.md)提出公开版本清单、按设备显式授权且默认关闭的数据同步、关系数据/附件边界与未来 Token 路由。当前源码仍是本地优先；规划不得当作现行调用链或已验收能力。

## 全局架构

### 文件地图

| 文件 | 职责 |
| --- | --- |
| [main.dart](../../../../missionbook-flutter/lib/main.dart) | 保留主应用、Android 后台和 Windows 浮窗的原生入口符号；安装诊断捕获并转发到各平台装配 |
| [android_planned_mission_background.dart](../../../../missionbook-flutter/lib/data/notifications/android_planned_mission_background.dart) | Android 无界面计划任务引擎的一次性装配、执行与释放 |
| [android_today_widget_background.dart](../../../../missionbook-flutter/lib/data/notifications/android_today_widget_background.dart) | Android 今日任务小组件的只读后台快照入口 |
| [android_usage_widget_background.dart](../../../../missionbook-flutter/lib/data/notifications/android_usage_widget_background.dart) | Android 使用统计小组件的只读后台快照入口 |
| [app.dart](../../../../missionbook-flutter/lib/app.dart) | 主组合根：创建共享数据库、应用服务、平台适配器和页面工作区 |
| [development_mode_controller.dart](../../../../missionbook-flutter/lib/application/assistant/development_mode_controller.dart) | 开发模式状态所有者：本机 DSH 环境、客户端、工作区、会话、模型同步、运行方式、能力兼容、工作台与审批 |
| [development_runtime.dart](../../../../missionbook-flutter/lib/application/assistant/development_runtime.dart) | 开发偏好安全存储、运行时形态端口与 Android 原生 PRoot/chroot 通道 |
| [windows_development_runtime.dart](../../../../missionbook-flutter/lib/data/assistant/windows_development_runtime.dart) | Windows 本机 DSH 运行时：探测 Node.js/npm、安装 `@deepseek-ai/dsh` 与托管 `dsh web` 子进程 |
| [development_runtime_platform.dart](../../../../missionbook-flutter/lib/data/assistant/development_runtime_platform.dart) | 按平台装配 Windows 本机运行时或 Android/默认运行时端口 |
| [development_compatibility.dart](../../../../missionbook-flutter/lib/application/assistant/development_compatibility.dart) | DSH 版本分类、端点/能力快照与诊断脱敏 |
| [development_workbench.dart](../../../../missionbook-flutter/lib/application/assistant/development_workbench.dart) | 插件与技能工作台模型、分组、搜索及 DSH 加载器 |
| [development_transcript.dart](../../../../missionbook-flutter/lib/presentation/assistant/chat/development_transcript.dart) | 开发消息纯函数分组与分层行组件 |
| [development_workbench_page.dart](../../../../missionbook-flutter/lib/presentation/assistant/workbench/development_workbench_page.dart) | 插件开关与技能浏览/预览/回填页面 |
| [DevelopmentRuntime.kt](../../../../missionbook-flutter/android/app/src/main/kotlin/chat/liuxin/mission_book/DevelopmentRuntime.kt) | Android PRoot/chroot 运行环境下载、校验、解包、启动与进程清理 |
| [RootProbe.kt](../../../../missionbook-flutter/android/app/src/main/kotlin/chat/liuxin/mission_book/RootProbe.kt) | 显式 `su -c` Root 探测：uid、su 路径与 Root 管理器 |
| [DevelopmentChrootPlanner.kt](../../../../missionbook-flutter/android/app/src/main/kotlin/chat/liuxin/mission_book/DevelopmentChrootPlanner.kt) | chroot 挂载、启动、卸载命令规划与注入校验 |
| [app_services.dart](../../../../missionbook-flutter/lib/app_services.dart) | `app.dart` 的 Dart part，定义服务对象所有权、重建与统一释放 |
| [app_shell.dart](../../../../missionbook-flutter/lib/presentation/shell/app_shell.dart) | 主导航、自适应工作区与未访问页面的按需挂载 |
| [app_database.dart](../../../../missionbook-flutter/lib/data/local/app_database.dart) | 当前开发结构（schemaVersion 20；新装 25 表，以 current_schema_test 为准）、建库、v19→20 增量迁移与连接约束 |
| [mission_detail.dart](../../../../missionbook-flutter/lib/domain/entities/mission_detail.dart) | 不可变完整快照，构造时由唯一核心推导阶段 |
| [execution_event_rules.dart](../../../../missionbook-flutter/lib/domain/rules/execution_event_rules.dart) | 完整阶段派生与执行合法性规则 |
| [mission_service.dart](../../../../missionbook-flutter/lib/application/missions/mission_service.dart) | 命令、显式维护和通知页面重读 |

### 主页面按需装载与刷新

AppShell 仍保留四个 IndexedStack 位置以维持导航状态，但未访问过的标签先用轻量占位；首次选中时才创建对应页面。已经访问的页面继续保留，切换离开后通过 `active` 标记停止无关刷新；期间收到 changes 或应用恢复时只记下待刷新状态，重新选中后再读取。该策略保留各页滚动、筛选和展开状态，不把后台通知当作新事实。

应用使用感知采用 Android 常开 JSONL 明细 + Dart 只读聚合，AI 通过唯一 `usage_query` 工具按需查询；页面见我页“应用使用”，设计见[应用使用感知](前端/应用使用感知.md)。桌面小组件分「今日任务」与「使用统计」两类：今日任务由 `TodayWidgetBridge` 发布有界排期快照；使用统计由无界面入口 `usageWidgetBackgroundMain` 复用同一 `AppUsageService` 生成当日快照，经 `mission_book/usage_widget` 通道写入原生缓存并由 JobScheduler 周期刷新。两者各自拥有外观存储、预览通道和设计契约（[今日任务 v2](../设计/小组件外观契约v2.md)、[使用统计 v1](../设计/使用统计小组件契约v1.md)）。

历史列表将日期分组改为一次遍历并由 SliverList 按可见范围构建卡片，同时按每页 30 条摘要分页（已取消同样分页），首屏不再装配全部结束任务；“我的”页累计统计改为轻量事实汇总，近 7 日活跃度单独查询，展示路径不再触发截止对账写事务。今天页的待补材料查询先用持久事实筛选候选，再装配完整详情并通过唯一 `deriveMissionPhase` 确认阶段。分析输入批量读取子项事实与总结，分块受控。详细调用见[任务与材料](前端/任务与材料/README.md)及[助手与总结](前端/助手与总结/README.md)。

### 双模式助手与开发运行时

助手页左侧顶部在“规划 / 开发”间切换，窄屏使用顶栏紧凑菜单，两者共用聊天页框架、输入区、模型目录和视觉组件。规划模式继续使用 Dart `agent_core`、现有业务工具与 MissionBook 数据库；开发模式由应用组合根 `_AppServices` 创建、经 `AssistantScope` 注入的唯一 `DevelopmentModeController` 管理，不经过 `AssistantController` 或业务仓储。关闭聊天页或设置页只保存草稿，不停止共享运行时；应用回到前台时按需重连。

Windows 原生支持开发模式：`development_runtime_platform.dart` 在 Windows 上注入 `WindowsDevelopmentRuntime`，探测本机 Node.js（支持优先读取应用私有目录 `%LOCALAPPDATA%\MissionBook\development_runtime` 中托管安装的 `@deepseek-ai/dsh`，回退全局 `dsh`），缺失时通过 `npm install --prefix` 安装，启动时直接以 `node <bin.js> web --host 127.0.0.1 --port 0 --no-open` 托管回环服务并在停止/释放时用 `taskkill /T /F` 清理进程树。Windows 不展示 PRoot/chroot 运行方式与 Ubuntu/桥接行，默认工作目录优先取 `directoryPicker/list` 或本机用户目录，不假定 `/root`。

Android 端有两种本机运行方式：`proot`（默认，无需 Root）和 `chroot`（需设备已 Root）。Root 只在用户显式检测后由 `RootProbe` 通过 `su -c` 探测 uid、su 路径和 KernelSU/Magisk/APatch/generic，结果不持久化。chroot 使用同一 rootfs，通过 `su -c` 挂载自包含的 `/proc`、`/sys`、`/dev`（tmpfs、devpts、`/dev/shm`、设备 bind 与 fd 符号链接），`chroot` 启动 DSH 并解析 token；停止按 guest pid → wrapper → 逆序卸载，应用进程被回收后按 pid 与 cmdline 校验清理孤儿。启动失败只清理本次挂载与临时进程，不修改 rootfs、不自动回退 PRoot。

运行环境下载地址、清单哈希、解包与启动参数由 Android 原生层处理，安装在应用私有目录；安装器支持清单进度、磁盘空间检查、Range 断点续传、取消、失败清理和更新检查。为执行 PRoot 中的 Node/工具链，Android 构建使用 targetSdk 28 与 `useLegacyPackaging = true` 的 jniLibs。Flutter 只接收安装进度和 loopback 启动地址，不展示或记录临时令牌。连接后读取 `RuntimeCapabilities`、`DshGoBridgeCapabilities` 和 `supportsEndpoint`，形成 `DevelopmentFeatureSupport`；DSH 已验证范围为 `>=0.2.0 <0.3.0`，较新或未知版本提示但不阻断基本聊天，诊断文本脱敏 token、URL 与 Key。

开发会话使用 DSH 自己的工作区、历史与逐次审批，支持会话重命名；规划和开发的草稿、附件、消息、历史与会话互不迁移。模型 Key 仍只来自助手安全存储，按凭据引用提交到本机 DSH，配置删除或 Key 缺失时清理，避免沿用旧凭据。开发权限来自 DSH 预设，首次连接采用其默认值而不是完全访问；PRoot 只翻译路径与系统调用，不是文件系统沙箱。聊天、设置、历史和工作台按 compact / medium / expanded 三档排布，消息分为用户气泡、过程行、最终回复、通知与审批；工作台只通过 `pluginManager/*`、`skills/list` 与 `workspaceFiles/readBytes` 读取或开关，不修改 DSH 安装目录、插件源码或技能文件。详见[助手与总结](前端/助手与总结/README.md)。

验证：`flutter analyze` 无问题，助手应用层与表现层 450 项测试通过，dsh_client 34 通过/1 跳过，Kotlin 单元测试与 APK 构建通过（含 x86_64/arm64-v8a PRoot 库与新原生类）。Android 15 / API 35 / x86_64 / SM-S9280（emulator-5556）在 2400×1080 与 1080×2400 布局验证 PRoot、真实模型、工具过程、最终回复、插件/技能工作台与 Root 不可用时 chroot 禁用；chroot 真机、Android 16 手机、Android 17 平板与正式 Release 下载尚未验证。

### 事实与事务

任务阶段由事件、材料、失败和排期共同推导，不保存可写 phase。事件为 START、PAUSE、RESUME、EXTEND、STOP、END；STOP 冻结到点计时，END 保存用户确认结果。七种阶段以[当前枚举](../../../../missionbook-flutter/lib/domain/entities/mission_phase.dart)及完整派生规则为准。

固定任务以计划开始为计时起点，原计划终点仅因明确 EXTEND 延后，调度唤醒和应用恢复不改变窗口。事务校验当前时间与快照后保存固定 START/STOP 的生效时刻；统一计时规则也按原排期修正旧的迟到 START 投影。详见[固定任务计时](前端/任务与材料/README.md#固定任务计时)。

材料可在执行前或执行后保存。材料、用户报告完成、模型评价和用户掌握是不同事实，互不冒充。材料修正追加历史，不覆盖旧内容；关联已有记录经过任务材料命令保存提交快照；来源内容和归属独立维护。

执行报告及必要 END 在任务命令事务内保存。到期 STOP 由应用服务在独立维护步骤先提交；旧快照导致报告冲突时，STOP 不会一起回滚。命令身份和已保存回执用于幂等重试。

自动调度也先独立提交到期 STOP，再在另一事务尝试 START；已补记 END 不进入开始候选。BEGIN 竞争只在正文尚未执行时按 SQLite 结果码有限重试，正文和提交失败不自动重放。见[调度与执行事务](前端/任务与材料/调度与执行事务.md)。

不带 AndReconcile 的 MissionService 查询保持纯读取；带该后缀的方法明确执行材料截止维护后再查。定时调度的开始/停止仍从专门维护入口进入，不在阶段 getter 内写库。

开发阶段只维护当前数据库结构，不保留历史版本转换代码与结构快照副本。v19 是初始数据基座：`AppDatabase.migration.onUpgrade` 对低于 v19 的库明确拒绝升级并保留原文件，v19 之后的结构变化必须按版本补增量迁移，不能再删表重建。现行 v19→v20 迁移在可重入的 `BEGIN IMMEDIATE` 事务内新增可空 `memory_items.content_hash` 与墓碑索引 `(forgotten, goal_id, content_hash)`，并把旧 `forgotten=1` 行清成只含哈希的墓碑（正文置空，版本与派生行删除，含正文的记忆回执脱敏保留）。加列前先检查 `PRAGMA table_info`，中断后重开可继续，不会因重复加列永久失败。备份恢复只额外兼容 v19：行数据先按同一哈希规则升级到 v20，再走当前结构的完整校验；更旧的 schema 备份仍严格拒绝。Windows 安装器仅保留 AppData 目录，不改变该数据库策略；升级前仍建议退出应用并备份。记录归属与材料提交使用独立入口和操作回执。详见[记录边界](前端/任务与材料/记录独立维护与材料快照.md)。

完整备份恢复先使用当前结构的隔离库校验，再以新附件键和数据库事务替换业务快照；App 暂停服务后执行恢复并重建工作区。版本要求和失败边界见[数据备份与恢复](前端/数据备份与恢复/README.md)。

## 跨模块数据流

```text
页面 / 助手工具 / 系统提醒
  → application 服务：校验意图、准备命令身份、组织附件
    → domain 仓储契约
      → data 仓储：共享 AppDatabase → 写锁 → 重读事实 → 校验 → 原子提交
    ← 提交成功后发送 changes
  ← 重新查询 MissionDetail → 唯一时间线 / 阶段推导 → 页面呈现

独立记录 → RecordService → DriftRecordRepository（内容）
                         → MissionService（关联任务材料）
记录和任务 → AttachmentCoordinator（共享附件与提交互斥）
长期记忆 → MemoryService / MemoryContextAssembler → DriftMemoryRepository（条目、主题别名、版本）
总结队列 → AnalysisService → DriftAnalysisStore → 已配置模型
```

## 目录职责与依赖方向

```text
平台 / Dart 入口
  ├─ main.dart → app.dart → App 工作区
  ├─ main.dart → data/notifications/android_planned_mission_background.dart → 后台应用服务与通知适配器
  ├─ main.dart → data/notifications/android_today_widget_background.dart → 今日任务只读快照
  ├─ main.dart → data/notifications/android_usage_widget_background.dart → 使用统计只读快照
  └─ main.dart → presentation/assistant/desktop/windows_assistant_overlay.dart → Windows 助手界面

presentation → application → domain
       └────────────→ core
data ───────────────→ application 中定义的端口 / domain 契约 / core 中无框架依赖的共享常量
app.dart 与 main.dart 装配入口 → 允许组合具体 data 实现和 presentation 页面
```

- `domain/` 持有业务事实、值类型、规则与仓储契约；不引用 Flutter、Drift 或外层目录。
- `application/` 组织用例、服务和对外端口；不引用 `presentation/`。平台能力的端口应定义在此，由 `data/` 实现。
- `data/` 实现持久化、网络、原生通道及平台差异；可以依赖 `application/` 的端口、`domain/` 契约和 `core/` 中无框架依赖的共享常量，不依赖页面或 `core/theme/`。
- `presentation/` 持有页面、导航外壳与局部展示组件；经 `application/` 获取用例和平台端口，不直接依赖 `data/`。
- `app.dart` 和 `main.dart` 属于组合边界，可以同时引用具体实现并把服务交给页面；Android 后台运行器位于 `data/notifications/`，只承载平台唤醒所需的装配与生命周期，不把后台入口混入前台工作区。这个例外不延伸到 `app_shell.dart` 或页面代码。

`application/platform/` 目前仍有五个直接 re-export `data/` 的历史门面，它们只是限制页面 import 路径，不构成真正的依赖倒置。测试把它们作为精确登记的迁移例外，禁止新增同类门面；后续按单个能力把契约移入 `application/`、由具体 data 类实现，再从组合根注入。不要把外观 DTO、平台通道和持久化实现整体搬层。

### 入口和文件拆分

`main.dart` 保留 Android / Windows 原生按 Dart 函数名查找的 `@pragma('vm:entry-point')` 回调；这些函数名受部署契约约束，后台实现可以放在对应的平台资源模块中，但不能因源码重构而改符号。`main.dart` 只做入口转发、主应用 bootstrap 和平台组合；后台运行器、通知桥接和普通页面分别归入 `data/notifications/` 与 `presentation/`，不再建立一个泛化的 `entry/` 目录。

新文件先按“谁拥有状态、谁负责生命周期、谁提供可独立复用的行为”选目录，再按业务对象与职责命名。避免用 `misc`、`utils`、`helper` 或空泛的 `manager` 收纳不相干代码。拆文件要保留一个清楚的状态所有者和调用方向；超过约 800 行只触发职责复查，不自动拆分。页面局部 part 与同一事务仓储协作者继续保留在原 library，避免把私有状态拆成大量参数。

`test/core/presentation_layering_test.dart` 扫描完整 `lib/presentation/`，并分别守卫 domain、application、data 和 presentation 的依赖方向。组合根的有意例外由文档说明，不通过把 UI 文件留在 `lib/` 根目录来绕过检查。

## 全局约束

跨模块装配、备份文件互斥、提醒恢复、工具核对和可靠关闭见[调用与失败恢复关系](调用与失败恢复关系.md)。

仓储拆分使用同一 Dart library 的具体协作者，事务和数据库连接仍由同一个仓储外观持有；part 文件不是独立连接或新的持久化层。各页面局部区域保持在所属页面 library 内，避免拆出无职责的公共组件。页面文件超过约 800 行时先检查是否混合了独立职责，只在存在明确局部区域时拆为同目录 part 文件：今天页已拆为 `today_header.dart`、`today_sections.dart`，助手会话页已将开发模式局部交互拆为 `assistant_page_development.dart`，助手操作卡已拆为结果区与提案编辑器；任务表单、目标大纲、助手悬浮入口、小组件外观编辑和 AppShell 仍保持单一 library，避免为了行数把状态与回调拆成大量参数。数据仓储按事务边界保持单类，不因行数把类体拆到 part。

模型调用失败不能更改任务事实。通知、前台和助手共用应用服务，不能绕过事件与材料命令直接写事实。应用退出先等待通知动作、截止与计划调度关闭，再关闭共享数据库；Web 不初始化本机通知存储。自动化与目标设备验收的范围见[整改记录](../审查/2026-10-31-全局样式与架构整改.md)。
