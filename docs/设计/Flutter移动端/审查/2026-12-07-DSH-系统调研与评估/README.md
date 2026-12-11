# MissionBook Flutter · DSH 系统调研与评估（汇总）

> 只读审查。基准工作树 `95009fa`，提交区间 `8a070e6^..95009fa`。不修改任何源码与配置。
> 本文件汇总四份分章（01 提交与项目状况 / 02 扫描与质量取证 / 03 DSH 集成与回归风险 / 04 AI 开发环境评估）。
> 结论以源码、`git show`、扫描结果与命令输出为准；文档仅作对照。行号取自当前工作区。
> 项目根实际为 `E:\working\missionbook\missionbook-flutter`（任务描述写作 `missionbook-flatter`，以实际目录为准）。

---

## 1. 结论摘要

1. **可用性（本机开发）**：**可用**。三处静态分析（根 / dsh_client / agent_core）均 `No issues found!`、退出码 0（`02:18-21`）；`lib/` 下 Dart 源码 0 条扫描告警（`02:256`）。工程防护（SHA-256 校验、`--restrict` 解包、可恢复安装事务、PID+cmdline 校验、chroot 白名单）属于同类「在 App 里跑 Linux」中做得较细的一档（`01:286`）。
2. **可用性（干净 clone 按文档首次使用开发模式）**：**会失败**。内置 rootfs 归档与清单被 `.gitignore:120-122` 排除，工作树 `assets/development_runtime/` 只剩 `licenses/`；缺资产时 `bundledManifest()` 返回 `null`、静默回退远端下载，而远端「尚未发布该资产」（`01:143,186`；`03:224,265`）。
3. **质量**：Dart 层干净，但静态分析有真实盲区——`analysis_options.yaml` 排除 `android/web/windows` 与 dsh_client 的 `test/tool`（`01:237`；`02:96`），因此 122 条 android / 176 条 web 告警所涉原生与编译产物**完全不在静态分析覆盖内**（`02:103`）。
4. **最高风险**：**发布合规与供应链真实性**，而非代码细节——`targetSdk = 28`（`build.gradle.kts:41`）、Release 仍用 debug 签名（`build.gradle.kts:50-55`）、AGPLv3 vendored 代码未声明分发策略（`01:183-188`）、运行时清单与归档同源且无签名校验（`DevelopmentRuntime.kt:653-695,711`）。
5. **真实数据泄露链（实现实证，非扫描噪声）**：备份默认包含 `assistantSettings`，导出时 `FlutterSecureStorage.readAll()` 把 `assistant_credential_*`（API Key 明文）写入**未加密 ZIP** 的 `local-resources.json`（`local_resources_io.dart:44`；`database_backup_service.dart:173`；`02:336-340`）。
6. **是否阻断构建/运行**：**不阻断**。`flutter analyze --fatal-infos`、`dart analyze` 均 0 issue；`security_scan` 为报告型工具，未安装 git hook，不参与门禁（`02:351-361`）。阻断点在「对外发布」，不在「本机运行」。
7. **DSH 集成最高风险**：能力探测失真与版本错配——HTTP carrier 的 `allowsEndpoint`/`supportsUplink` 恒真（`carrier.dart:54,48`），能力降级判断失真（`03:71,202,306`）；客户端 vendored 冻结、引擎滚动升级、升级成功即删 `rootfs.previous` 无回退（`03:175,231,258`）。
8. **推荐动作**：先定性发布路线（侧载/商店）与许可，再补「运行时清单签名 + 回滚保留 + 不可变版本 tag + 纯 Dart 假 carrier 端到端测试」，并修文档四处不一致（§11）。

> 交叉校验：四章结论与任务给定量化口径一致——**6 个提交**、`dsh_client` 296 文件/139220 行、Kotlin 2329 行/8 文件、8 个 `.so`、`targetSdk 28`、1391 条告警（critical 803/high 4/medium 100/low 318/info 166）、扫描耗时 `18min 52s`。唯一需澄清的是口径细节：**`SQL_INJECTION` 275 是规则总数，其中 `web/drift_worker.js` 占 173 条**，并非全部来自 web 编译产物（`02:177-178`）。除此之外未见章节间矛盾。

---

## 2. 范围与方法

| 项 | 内容 | 证据 |
| --- | --- | --- |
| 分支/区间 | `main` 分支 `8a070e6^..95009fa`，两端均实测存在 | `git log --oneline 8a070e6^..95009fa` → 6 条；`HEAD=95009fa` |
| 提交数 | **6 个**（任务描述写 7，实际 log 为 6） | `git log` 实测 |
| 时间跨度 | 同一天 03:21–10:50（约 7.5 小时） | `01:16` |
| 变更规模 | 438 文件，原始 +162124/-7361；忽略空白 +157240/-2477 | `01:17-18` |
| 静态分析 | `flutter analyze --fatal-infos`（根）、`dart analyze`（dsh_client / agent_core） | `02:16-21` |
| 安全扫描 | `security_scan action=scan mode=both`，`18min 52s`，1391 条 | `02:117-134` |
| 工具版本 | Flutter 3.47.7 / Dart 3.13.5（stable），路径 `/d/Environment/flutter/bin` | `02:6`；`04:137` |
| 取证方式 | 只读命令 + 内置扫描 + `git show` + 文件读取/`grep` 行号定位；未修改源码 | 全部章节 |
| 局限 | 未跑真机/模拟器；未跑 `flutter test`/`gradlew test`；未跑 live DSH；未做依赖 CVE/SBOM 审计；未审计 `.so` 与 rootfs 内容 | `01:299-304`；`02:369-378` |

---

## 3. 项目整体状况

### 3.1 技术栈

| 层 | 事实 | 证据 |
| --- | --- | --- |
| Flutter/Dart | 声明 SDK `^3.11.0`；应用版本 `0.2.32+2034` | `pubspec.yaml:6,9` |
| 实际 SDK 下限 | lock 解析 `dart: >=3.12.0`、`flutter: >=3.44.0`（高于声明） | `pubspec.lock:1322-1324`；`04:135-137` |
| 数据库 | Drift `2.34.0`，`schemaVersion=20`，新装 25 表 | `pubspec.yaml:19`；`app_database.dart:90` |
| Android | Kotlin，`targetSdk=28`（硬编码），JVM 17 | `build.gradle.kts:38-41` |
| 原生运行时 | PRoot 4 库 ×2 ABI（8 `.so`）+ chroot 脚本 + `su -c` 探测 | `01:89,170` |
| vendored 包 | `packages/dsh_client` 296 文件/139220 行（lib 73 文件/42323 行，test 139 文件/1628 用例） | `01:19,226` |

### 3.2 模块划分（实测规模）

| 目录 | 规模 | 职责 |
| --- | --- | --- |
| `lib/` | 435 文件 / 128160 行 | 应用 domain/application/data/presentation |
| `packages/agent_core/lib` | 31 文件 | 无业务依赖的 Dart Agent 基座 |
| `packages/dsh_client/lib` | 73 文件 / 42323 行 | vendored DSH Web 客户端 |
| `android/app/src/main/kotlin` | 35 文件 / 15939 行 | Android 宿主、通道、悬浮窗、开发运行时 |
| `test/` | 196 文件 | Flutter 单测/组件测试 |
| `tool/` `test_driver/` | — | 构建验证脚本、集成驱动 |

证据：`01:224-231,249-254`。

### 3.3 构建与测试入口

| 入口 | 命令/文件 |
| --- | --- |
| 依赖/版本 | `pubspec.yaml`（版本号同时驱动 Windows 安装包） |
| 静态分析 | `flutter analyze --fatal-infos`（`analysis_options.yaml:1`） |
| Flutter 测试 | `flutter test`（`test/` 196 文件） |
| Kotlin 单测 | `./gradlew :app:testDebugUnitTest`（11 类 / 123 个 `@Test`） |
| vendored 包 | `dart test -x live`（`packages/dsh_client`，139 文件/1628 用例） |
| Windows 安装包 | `tool/windows/*.ps1` + `installer/MissionBook.iss`（Inno 6.7.4，固定 URL+SHA-256） |
| Android 构建 | `android/gradlew`（PRoot 经 `jniLibs` 直打包，无 CMake/NDK 编译） |

证据：`01:234-243`；`04:46-51,116-128`。

### 3.4 文档一致性

14 条逐一核对，**4 处不一致**（`01:263-278`）：

- ❌ **内置 rootfs 完全缺失**：`44f66b7` 已实现内置优先（`DevelopmentRuntime.kt:731-770`），但助手 README 仍写「远端尚未发布、仓库已在本机准备」且工作树无资产（`01:270-271`）。
- ❌ **教学入口被删**：`8a070e6` 删掉 `docs/README.md` 的「教学与学习」整节，与 `AGENTS.md:7` 冲突（`01:275`）。
- ❌ **dsh_client 来源/许可零记录**：AGPLv3 与 upstream commit 仅在包内 `THIRD_PARTY_NOTICES.md`、`LICENSE`（`01:277`）。
- ⚠️ 口径含糊：文档「4 个测试文件 34 通过」只是子集，包内实为 139 文件/1628 用例（`01:272`）。

---

## 4. 提交区间审查结论（逐提交）

| # | 提交 | 一句话结论 | 直接证据 |
| --- | --- | --- | --- |
| 1 | `8a070e6` | 区间最大提交：引入 vendored 13.9 万行 `dsh_client` + 原生运行时 + targetSdk 28 + 8 个 `.so`，同时删教学入口 | `--stat` 默认被截断易误判；`build.gradle.kts:15-19,39-41`；`01:63,65-92` |
| 2 | `c5c5a94` | 正向加固：Range 续传、磁盘空间、取消、孤儿清理（PID+cmdline 校验）；小风险为 `cmdline.contains` 可能误杀 | `DevelopmentRuntime.kt:271-278,702-710,789-802,430-438`；`01:93-107` |
| 3 | `1753faf` | `.gitignore` 加 `/.trae/`，单行无代码影响，无风险 | `01:109-111` |
| 4 | `b0d2558` | 第二大提交：PRoot/chroot 规划器 + `su -c` 探测 + 安装事务 + UI 缩放；含 3801 行 CRLF→LF 噪声 | `DevelopmentChrootPlanner.kt:248-343`；`RootProbe.kt:38-144`；`01:113-131,194` |
| 5 | `44f66b7` | 内置运行时 + `noCompress bin` + UI 统一；但资产未入库，构建不可复现 | `.gitignore:120-122`；`build.gradle.kts:22-25`；`01:134-145` |
| 6 | `95009fa` | 会话文件夹 + 开发偏好隔离；未升 schema（正确）；改动了首轮摘要清理时序需回归 | `drift_session_store.dart:30,127-130`；`assistant_sessions.dart:338-345`；`01:147-159` |

**提交卫生判断**（`01:287`）：单日 6 个大提交、单提交 3.8k 行整文件换行重写、`8a070e6` 一个提交同时做「vendored 包 + 原生运行时 + 文档重构 + 删教学入口」，使二分定位与审查成本极高。

---

## 5. 代码扫描与质量结果

### 5.1 汇总表

| 指标 | 数值 | 证据 |
| --- | --- | --- |
| 静态分析（根） | `No issues found!` / 退出码 0 | `02:18-19` |
| 静态分析（dsh_client / agent_core） | 均 `No issues found!` / 退出码 0 | `02:20-21` |
| security_scan 总告警 | **1391** | `02:125-134` |
| 严重级分布 | critical 803 / high 4 / medium 100 / low 318 / info 166 | `02:127-133` |
| 来源分布 | RUle_AI 832 / AI_FULL 559 | `02:123` |
| 扫描耗时 | `18min 52s`（30 分钟超时余量约 37%） | `02:120,348` |

### 5.2 模块 × 严重级（仅列主要）

| 模块 | 合计 | critical | high | medium |
| --- | --- | --- | --- | --- |
| docs | 731 | 522 | 2 | 57 |
| output | 187 | 51 | 0 | 7 |
| web | 176 | 173 | 0 | 0 |
| android | 122 | 15 | 1 | 20 |
| windows | 63 | 23 | 1 | 8 |
| packages/dsh_client | 61 | 9 | 0 | 7 |
| packages/agent_core | 13 | 1 | 0 | 0 |
| **lib** | **6** | 4 | 0 | 0 |
| 其余（assets/tool/test/README 等） | 28 | — | — | — |

证据：`02:138-154`。

### 5.3 噪声识别（不可直接当缺陷）

- **`PATH_TRAVERSAL` 522 条**：499 条落在 `docs/**/*.md` 的 Markdown 相对链接，4 条在 `lib/presentation/README.md`，另有 `output/` 与少量 `tool/*.cpp`（`02:177,256`）。这是「文档链接被判路径穿越」的规则噪声。
- **`SQL_INJECTION` 275 条**：`web/drift_worker.js:173`（dart2js 编译产物字符串拼接）、`android/**/*.kt` 15 条（`+` 拼接）、`docs` 23、测试夹具 9、`output` 36（`02:178`）。属「字符串拼接被判 SQL 注入」的规则噪声。
- **`HARDCODED_CREDENTIAL` / `SECRET_DETECTION`**：命中全部为测试占位（`sk-test`、`abc_DEF-123`、`dummy-value-not-a-secret`）或回环地址，**无生产可用密钥**（`02:262-274`）。
- **`lib/` 6 条**全部在 `lib/presentation/README.md`（文档），**Dart 源码 0 条**（`02:245-256`）。

### 5.4 真实问题分级

**P0（发布前必须回答）**

| # | 问题 | 证据 |
| --- | --- | --- |
| P0-1 | 备份把 `assistant_credential_*`（API Key）明文写入未加密 ZIP | `local_resources_io.dart:44`；`database_backup_service.dart:173`；`02:336-340` |
| P0-2 | 运行时清单缺签名校验，清单与归档同源，SHA-256 仅证明完整不证明发布者 | `DevelopmentRuntime.kt:653-695,711`；`02:191,331` |
| P0-3 | `targetSdk=28` 放弃商店分发并关闭系统默认加固 | `build.gradle.kts:41`；`01:183` |
| P0-4 | Release 仍用 debug 签名 | `build.gradle.kts:50-55`；`01:187` |
| P0-5 | 内置 rootfs 未入库导致构建不可复现、干净 clone 首用失败 | `.gitignore:120-122`；`01:186` |

**P1（显著风险 / 变更成本）**

- Windows `byte_buffer_streams.h:41` `ReadBytes` 整型溢出越界、`ReadAlignment` 除零（`02:188,234`）——vendored Windows 引擎 C++ 层。
- Agent 间接提示词注入（联网内容可操纵工具调用）（`02:189`）。
- vendored `dsh_client` 能力探测失真（`carrier.dart:54`）+ AGPLv3 分发义务（`01:184`；`03:71`）。
- `.so` 与 rootfs 无版本/无构建脚本/无来源 URL，替换无据可查（`01:191`）。
- PRoot 非沙箱：与应用数据库同处私目录，未评估可见范围（`01:192`）。
- 139 个 dsh_client 测试文件被排除分析，易被误读为「整体已验证」（`01:193`）。

**P2（可延后 / 清理）**

- `network_security_config.xml:7` 的 `10.0.2.2` 明文（仅模拟器需要）（`01:200`）。
- 安装进度把内置复制报成 `phase=downloading`（`01:201`）。
- `assistant_entry_test.dart` 3801 行整文件 CRLF→LF 噪声（`01:194`）。
- `.artifacts/`、`.security/` 游离未忽略（`04:165`）；根 `analysis_options.yaml` 未排除 `.agents/**`（`04:166`）。

---

## 6. DeepSeek Harness 集成评估

### 6.1 调用链摘要（原生 → 连接 → 能力 → 会话/模型/审批）

```
UI 控制器 → LocalDevelopmentRuntime(Dart) → DevelopmentRuntime.kt(原生)
  → [安装: manifest → 空间检查 → Range 续传 → 字节数+SHA-256 → InstallTransaction 原子替换]
  → [启动: ServerSocket 选端口 → dsh web → stdout 捕获 token → loopback 120 s]
  → DshClient.connect(launchUrl)
  → GET /?token → 303 + Set-Cookie(dsh-auth-*)
  → WS /api/remote.mux → $events 首帧 {type:ready, clientId, host.home}
  → readRuntimeCapabilities / readDshGoBridgeCapabilities（unawaited）
  → workspace/follow、permissionPresets/catalog、session/list、session/follow
  → _syncModels → providerSettings / credentials/set / setModel
  → session/prompt、session/cancel、$events/result（审批）
```

五层：**Carrier（可插拔传输）→ Connection（HTTP/cookie/Host/WS）→ RPC（`<namespace>/<method>`）→ Mux（`$events`/generations/退避）→ Client（高层 API）**（`03:29-45,79-115`）。耦合以**字符串常量**为主：端点名、事件名、字段名、状态码，无机器可读契约/协商层，仅在两个探测端点有 `v` 字段（`03:71`）。

### 6.2 五维评级

| 维度 | 评级 | 依据 |
| --- | --- | --- |
| **可靠性** | 良 | 重连指数退避+抖动（`mux.dart:81-88,444-460`）；`watch()` 断线重开 `session/follow`、连续 6 次无快照才结束（`session_api.dart:1006-1138`）；审批按 `eventId` 幂等、超时补 `cancel`（`session_api.dart:74,1071-1089`）。风险：能力探测 `unawaited`、工作区首帧仅等 4 s（`03:159-161`） |
| **通用性** | 符合设计（本机单传输） | 本机 HTTP 单传输是刻意设计；Carrier 抽象服务本机 HTTP、fake carrier 测试与未来本机传输替换（如 Unix socket）。`dsh_remote` 是上游示例，跨机远程不在设计范围（`03:165-167`）；能力探测硬限 HTTP carrier（`runtime_capabilities.dart:249-256`）。真正要修的是 `allowsEndpoint` 恒真（已列 P0-E），不是「补远程」 |
| **稳定性** | 良 | 连接/能力/会话/工作区/模型同步均有 generation 或 `identical(client)` 判定防迟到覆盖（`03:172`）；`dispose()` 全量清理（`03:173`）；收尾先 SIGTERM 再回收 PRoot，pid+cmdline 双重校验（`03:174`）。弱点在安装后不留上一版（`03:175`） |
| **兼容性** | 中 | 区间 `>=0.2.0 <0.3.0`，预发布不改区间（`development_compatibility.dart:6-26`）；靠「未知字段/条目丢弃」抗新增，但抗不了改字段/改语义；0.2.2 的 `session/control→changes` 是历史漂移样本（`03:179-182`） |
| **可维护性** | 弱 | vendored 复制而非依赖（`pubspec.yaml:8` `publish_to: none`），无同步脚本/`UPSTREAM.md`/契约快照；AGPLv3 义务未在仓库说明分发策略（`03:186-189,212-217`） |

### 6.3 关键缺陷

- **能力降级失真**：`Carrier.allowsEndpoint`/`supportsUplink` 默认恒真（`carrier.dart:54,48`），`FeatureSupport` 以 `supportsEndpoint` 判断「端点可用」会误判 HTTP carrier 全能力（`03:71,202,306`）。
- **版本分类不门禁**：`classifyDshVersion` 结果只用于设置页图标/文案，**任何连接/写操作/审批都不因「较新/较旧/未知」阻断**（`development_mode_controller.dart:212-213`；`03:137`），版本错配时用户只看到一行提示。

---

## 7. 版本更新回归风险

### 7.1 风险表（触发变化 → 失效功能 → 影响面 → 概率）

| # | 上游变化（触发） | 失效功能 | 影响面 | 概率/严重度 | 证据 |
| --- | --- | --- | --- | --- | --- |
| R1 | 端点增删/改名/改签名 | 对应功能直接失效；核心会话端点失效=无法聊天 | 全功能 | 概率中/严重**高** | `session_api.dart:329-465,818-868`；`03:199` |
| R2 | `$events` 帧/握手变化（ready 字段、首帧顺序、waterfall） | 连接判协议失败或审批/问题不上浮 | 连接+审批 | 概率中/严重**高** | `mux.dart:356-379`；`models.dart:1973-2003` |
| R3 | 鉴权/重定向变化（cookie 名、303、Host fence、token 位置） | 完全无法登录 | 连接门 | 概率低/严重**高** | `connection.dart:318-346,537-574,689-698` |
| R4 | 能力探测字段缺失或 `v` 变化 | 降级判断失真（本就恒真） | 能力/工作台 | 概率高/严重**中高** | `runtime_capabilities.dart:191-217`；`carrier.dart:54` |
| R5 | 模型/provider 协议变化 | 模型同步失败、Key 写入失败 | 模型同步 | 概率中/严重中 | `providers_api.dart:10-27`；`03:203` |
| R6 | 插件/技能 API 改名 | 工作台为空/分组错误 | 工作台 | 概率中/严重中低 | `development_workbench.dart:142-143` |
| R7 | 权限预设枚举/默认值变化 | 预设显示原始值/默认不被识别 | 权限 | 概率低/严重中低 | `development_mode_controller.dart:21-48,752-768` |
| R8–R10 | 上传上限 / HTTP 状态码语义 / 事件字段改名 | 大文件被拒 / 错误提示误导 / 审批信息不全 | 局部 | 概率低/严重低–中低 | `session_api.dart:479-548`；`errors.dart:48-65`；`models.dart:1026-1060` |

### 7.2 版本固定/校验现状

- 下载地址是**滚动 tag**：`https://github.com/.../releases/download/development-runtime`，不是版本号（`development_runtime.dart:195-200`；`03:225`）。
- 升级判断 `updateAvailable = installedVersion != manifest.version`，**纯字符串不等、无升降级语义**（`03:230`）。
- 内容校验强（大小+SHA-256+事务回滚+Range 续传），但**版本选择几乎不设防**；安装成功后 `rootfs.previous` 立即删除，无长期回退（`03:231-234`）。
- 内置清单恒 `null`（资产未入库），每次安装都需在线（`03:224`）。

### 7.3 客户端 × 引擎错配矩阵（要点）

同一 ABI 只有一份 `rootfs`，不能双版本并存（`03:238`）：

| 组合 | 表现 | 保护 |
| --- | --- | --- |
| 旧客户端 + 旧引擎（0.2.x） | 已验证路径，最稳 | 有 |
| 旧客户端 + 新引擎（0.3.x） | R1/R2/R3 任一命中即断/缺能，未命中基本可用但提示「较新未验证」 | 仅提示，不门禁 |
| 新客户端 + 旧引擎（≤0.2.0） | 新端点 404 → 对应功能失效；核心向后兼容仍可聊 | 仅提示「较旧」 |
| 新客户端 + 新引擎 | 取决于 vendored commit 是否先跟上 | 无自动约束 |

---

## 8. 风险规避方案（可执行到文件/流程/门禁层）

### 8.1 兼容性测试矩阵（分层）

| 层 | 措施 | 落地文件 | 验收 |
| --- | --- | --- | --- |
| L1 fixtures | JSON 帧、清单 golden | `packages/dsh_client/test/fixtures/` | golden diff 为空 |
| L2 fake carrier | in-memory carrier 回放 `$events`/follow/approval | `test/support/fake_dsh.dart` + 新增应用侧 fake **carrier**（替代现 `_FakeClient`，`03:189`） | 端到端回放全绿 |
| L3 契约快照 | 端点名/事件名/字段名/状态码 golden + 哈希 | 新增 `packages/dsh_client/dsh_client_contract.json` | 源码与契约哈希一致 |
| L4 live | 目标 DSH 版本端到端 | `live_dsh_go_test.dart`（`DSH_GO_LIVE_URL`） | 目标版本通过 |

### 8.2 适配层设计

- ① **能力判定不再信恒真 `allowsEndpoint`**：改为「探测结果 ∨ 端点探测 404 结果」，落在 `development_compatibility.dart` / `runtime_capabilities.dart`（`03:256`）。
- ② **端点白名单降级**：维护 `endpoint → minVersion` 表，调用前过滤（`session_api.dart`）。
- ③ **协议版本协商**：连接后读 `runtime-capabilities.v` / `dsh-go/v1` 的 `v`，存诊断并在 `DshClient` 暴露 `protocolMajor`（`03:256`）。

### 8.3 依赖锁定

- vendored commit 固定（已 pin `e62b06b7…`）+ 扩充 `THIRD_PARTY_NOTICES.md` 记录验证版本号与日期（`03:257`）。
- 生成版本控制的 `dsh_client_contract.json`（端点/事件/字段/状态码哈希），CI 校验（`03:257,346`）。
- 升级 checklist：diff 常量、握手、状态码、跑三相测试（`03:257`）。
- 下载地址改**不可变 tag**（如 `development-runtime-v0.2.1-rc.2`），`checkUpdate` 再读 `latest` 作提示（`03:263`）。

### 8.4 回滚机制

- ① 保留 `rootfs.previous` 至下次**成功启动**再清（改 `InstallTransaction.commit` 末段，`03:258`）。
- ② 增加显式 `rollback()` 通道（`MainActivity.kt` 方法通道）。
- ③ 若要双版本并存：`rootfs.<version>` + 指针文件（`03:258`）。
- 验收：人为破坏新版本后能一键回旧版并成功启动。

### 8.5 优先级

| 优先级 | 项 | 门禁层 |
| --- | --- | --- |
| **P0** | 修 `FeatureSupport` 能力判定 + 补 fake carrier 端到端 | 单测门禁 |
| **P0** | 下载地址改不可变 tag + 清单写 `minClientVersion`，超范围**阻断高风险写**（保留基本聊天） | 客户端 semver + 远端清单 |
| **P1** | 保留 `rootfs.previous` + 一键回退；补「旧客户端×新引擎」契约测试 | 发布前 contract |
| **P1** | `dsh_client_contract.json` 入库 + CI 校验 | CI 红灯即阻断 |
| **P2** | 扩充脱敏正则（cookie `v1.*`/`dsh-auth-*`、`apiKeyEnv`、非 Bearer `Authorization`）；`probe --record` 不落敏感值 | 诊断/日志 |

---

## 9. 适用场景、实际表现、优缺点

| 维度 | 结论 | 证据 |
| --- | --- | --- |
| Android 真机、需 DSH 全量能力 | **适用**（会话/模型/provider/插件/技能/工作区/审批/实时 watch） | `03:273` |
| 纯净离线首装 | **不适用**（内置清单缺失，需在线下载） | `03:224,274` |
| Windows/Web | **不适用**（无原生通道，控制器 `supported=false`） | `03:168,275` |
| 跨机多端共享引擎 | **不在设计范围**（本机回环是本项目唯一目标） | `03:166,275` |
| 已有可追溯记录 | 安装器进度/空间/Range/取消/更新检查、token 只走内存、能力探测与 `>=0.2.0 <0.3.0` | `03:281-282` |
| 可复核测试 | 兼容分类、安装不自动连接、能力失败降级、断开迟到不覆盖、脱敏 | `03:287-289` |
| 未验证 | 0.2.x/0.3.x 真机端到端、安装成功记录、断线 resync、审批重投、provider 写入、脱敏覆盖 cookie/apiKey | `03:291-298` |

**优缺点**（`03:302-308`）：

| 优点 | 缺点 |
| --- | --- |
| 分层清晰，`$events`/generations/resync 复用，新增 carrier 成本低 | 端点/事件/字段全为字符串常量，无契约与协商 |
| 安装包内容校验强（大小+SHA-256+事务回滚+Range） | 版本选择不设防（滚动 tag、无签名、仅字符串不等） |
| token 只走内存，cookie 绑 authority，错误文本脱敏 | 能力探测在 HTTP carrier 恒真，降级失真 |
| 大量 generation 判定防迟到覆盖 | 提交后不留上一版，缺回滚/双版本并存 |
| 测试分层完整（fixture/fake host/live） | vendored 无同步机制；应用层无 fake carrier 级回放 |

---

## 10. 替代集成方案与版本管理方案对比

### 10.1 集成方案对比（`03:313-320`）

| 方案 | 可行性（本仓证据） | 优点 | 风险 |
| --- | --- | --- | --- |
| **当前：vendored `dsh_client` + 原生安装引擎** | 已落地（`pubspec.yaml:27-28`；`DevelopmentRuntime.kt`） | 构建自包含、无 pub 网络依赖、可自由改 | 与上游漂移不可见；升级靠人工；AGPL 合规 |
| 跨机远程 carrier（上游示例） | **不在本项目范围**（`packages/` 无 `dsh_remote`） | 无（本项目目标为本机回环） | 需自建隧道、端到端鉴权、延迟；本机传输替换（Unix socket/端口转发）可选 |
| 原生 Node 子进程（不经 PRoot） | **未实现** | 少一层路径翻译 | 受 SELinux/ABI 限制，需重做启动器 |
| 纯 Dart `agent_core` 直连 | 已有 `packages/agent_core`（`pubspec.yaml:25-26`） | 无引擎/安装/版本错配 | 失去 DSH 全能力；两套状态源 |
| 改用 pub 发布包 | 当前 `publish_to: none` | 升级可追踪 | 需上游同意发布，需放弃本地改 |
| fork 上游 / submodule | 未做 | 可持续合并 / pin 明确 | 维护双仓 / 构建链路复杂 |

### 10.2 版本管理方案对比（`03:324-329`）

| 方案 | 可见性 | 升级成本 | 构建约束 | 判断 |
| --- | --- | --- | --- | --- |
| vendored（现状） | 低 | 高 | 无 | 短期可用，需补契约+清单 |
| fork | 中 | 中 | 需维护远端 | 长期跟上游时选 |
| 上游 pub 依赖 | 高 | 低 | 需上游发布 | 最理想但不可控 |
| submodule | 高（pin） | 中 | 需子模块初始化 | 多仓协作时选 |

**选型建议**：短期维持 **vendored 但补齐契约快照与不可变 tag**；若明确要跟随上游，转向 **fork + 定期 merge**；追求 `pub upgrade` 且可影响上游时，推动 **上游 pub 发布**。当前阶段不建议 submodule（Android 离线构建链路会复杂化）。

---

## 11. 改进任务清单

> **2026-12-07 已落地**：P0-A 备份默认排除 `assistant_credential_*`（`local_resources_io.dart:44-53,94-111`）；P0-B 清单 ECDSA P-256 签名校验 + 生成脚本（`ManifestSignature.kt`、`DevelopmentRuntime.kt:764-812`）；P0-C 按约定**仅记录不改配置**；P0-D 内置缺失显式失败（`development_runtime.dart:188-330`）；P0-E fake carrier 端到端（`test/support/fake_dsh_carrier.dart`）+ 端点观测判定（`carrier.dart:121-129`）。另有 PRoot 回环强制（`DevelopmentRuntime.kt:296-336`）。验证：`flutter analyze --fatal-infos` 0 issue、`flutter test` 1678 pass/55 skip/1 已知环境失败、`dsh_client` 2259/3/5 持平、debug APK 安装并冷启动 2452 ms。详见 `docs/审查/2026-12-07-质量加固/09-修复与优化验收.md`。剩余项见该报告 §6。

### P0（发布前必办）

| # | 目标 | 涉及文件 | 验收口径 |
| --- | --- | --- | --- |
| P0-A | 备份不再明文导出 API Key（改为不纳入备份或加密） | `lib/data/backup/local_resources_io.dart:44`；`backup_service.dart:6,17`；`database_backup_service.dart:173` | 导出 ZIP 内 `local-resources.json` 不含 `assistant_credential_*`，或 ZIP 加密 |
| P0-B | 运行时清单加签名（公钥哈希硬编码在原生层） | `DevelopmentRuntime.kt:653-695,711` | 篡改清单/归档组合后安装被拒 |
| P0-C | 发布路线定性：targetSdk 28 给豁免/改侧载；Release 换正式签名 | `build.gradle.kts:41,50-55` | 产物可上架或明确侧载；`signingConfig` 非 debug |
| P0-D | 内置 rootfs 生成脚本+校验清单入库（归档可外置）；CI 检查干净 clone 构建后资产存在 | `.gitignore:120-122`；`assets/development_runtime/`；`DevelopmentRuntime.kt:731-737` | 干净 clone 后 `manifest-*.json` 存在，或显式失败而非静默回退 |
| P0-E | 修 DSH 能力判定 + 补 fake carrier 端到端测试 | `carrier.dart:54`；`development_compatibility.dart`；`test/support/` | 缺能力但端点可用/不可用两态单测通过；无 `_FakeClient` 直替 |

### P1（显著风险）

| # | 目标 | 涉及文件 | 验收口径 |
| --- | --- | --- | --- |
| P1-A | 下载地址改不可变 tag + 清单写 `minClientVersion`；超范围阻断高风险写 | `development_runtime.dart:195-200`；`DevelopmentRuntime.kt:121-128` | 客户端 semver 比较生效；旧客户端对新引擎禁用 danger-full-access |
| P1-B | 保留 `rootfs.previous` 至下次成功启动 + 一键回退 | `InstallTransaction.kt:89-94`；`MainActivity.kt` 通道 | 破坏新版本后能一键回旧并成功启动 |
| P1-C | `dsh_client_contract.json` 入库 + CI 校验 | `packages/dsh_client/`；CI 脚本 | 契约哈希与源码一致，CI 红灯即阻断 |
| P1-D | vendored 上游声明补全（commit/AGPL 义务/测试排除原因/139 文件验证状态） | `THIRD_PARTY_NOTICES.md`；`docs/架构/README.md:72` | 文档可回答「谁签名、许可、验证范围」 |
| P1-E | 补 SDK 声明与 lock 一致 + CI 固定 Flutter 版本 | `pubspec.yaml:9`（`^3.11.0`→`^3.12.0`）；CI `channel: stable` | 声明下限=lock 下限；CI 钉版本号 |
| P1-F | 根分析配置排除 `.agents/**`；`.artifacts/`/`.security/` 纳入忽略或正式入库 | `analysis_options.yaml`（加 `exclude`）；`.gitignore` | 分析无 `package:test` 噪音；`git add .` 不带个人偏好 |

### P2（清理）

| # | 目标 | 涉及文件 | 验收口径 |
| --- | --- | --- | --- |
| P2-A | 去掉 `10.0.2.2` 明文（或仅 debug 生效） | `network_security_config.xml:7` | release 包无模拟器明文域 |
| P2-B | 清理 3801 行 CRLF→LF 噪声并统一换行策略 | `assistant_entry_test.dart`；`.gitattributes` | `git diff -w` 反映真实改动 |
| P2-C | 进度文案区分「内置复制」与「远端下载」 | `DevelopmentRuntime.kt:743-770` | 内置路径 `phase` 不再报 downloading |
| P2-D | 修文档四处不一致（内置 rootfs / 教学入口 / AGPL / 测试口径） | `docs/README.md`；助手 README；`AGENTS.md:7` | 按文档操作可成功；「450/34」改为可复现命令 |
| P2-E | 扩充脱敏正则（cookie、`apiKeyEnv`、非 Bearer `Authorization`）；确认 `probe --record` 不落敏感值 | `development_compatibility.dart:111-132`；原生 `sanitizeStartOutput` | 真机脱敏日志复验无 token 残留 |

---

## 12. 未验证项与注意事项

1. **未跑真机/模拟器**：`SYSTEM_ALERT_WINDOW`、截屏、备份导入、chroot 挂载/卸载、`su -c` 边界均未真机复跑（`02:376`；`01:302-304`）。
2. **未跑单元测试全量**：`flutter test`、`gradlew test`、`dart test -x live` 的实测通过率未取；01/04 中的数字为静态统计（`01:257,301`）。
3. **未跑 live DSH**：0.2.x/0.3.x 端到端（登录→会话→prompt→审批→模型切换）未验（`03:293-298`）；跨机远程不在范围；本机路径的真实设备端到端仍未验。
4. **未做 CVE/SBOM 依赖审计**：内置 `security_scan` 不查依赖漏洞库，`dart pub outdated` 未纳入（`02:375`）。
5. **未审计二进制**：8 个 `.so` 与 rootfs 归档内容未审计，仅 3 份 license 文本；`backend` 对数据库可见范围未评估（`01:89,192,303`）。
6. **扫描覆盖局限**：`flutter analyze` 无被分析文件清单，2.5s 来自 `.dart_tool` 增量缓存；`android/web/windows` 不在静态分析范围（`02:101-103,373`）。
7. **扫描超时余量**：`.security/scan-config.json` 硬上限 30 分钟，本次 18m52s 余量约 37%，仓库继续增长可能被截断（`02:348`）。
8. **AI 环境不可搬运**：`.codeartsdoer/` 含本机绝对路径与 SQLite 索引、`.idea/`、`.cache/`（39M）换机必须重建，不可作项目资产（`04:84,185`）。
9. **全局规则不可复现**：`C:\Users\...\.claude\CLAUDE.md` 仅存在于个人主目录，任何依赖它的产出需能在仅有仓库条件下解释（`04:98`）。
10. **交叉校验提醒**：`SQL_INJECTION` 275 为规则总数（web 173、android 15、docs 23、夹具 9、output 36 等），勿笼统归为「web 编译产物的 275 条」。

---

## 13. 分章索引

| 章 | 文件 | 行数 | 重点 |
| --- | --- | --- | --- |
| 01 | `01-提交与项目状况.md` | 334 | 6 个提交逐条审查、技术栈/模块/入口、文档一致性 14 条、P0–P2 分级、证据索引 |
| 02 | `02-扫描与质量取证.md` | 1777 | 静态分析 0 issue、security_scan 1391 条（含附录 A 全量告警）、噪声识别、脱敏实证、备份泄露链 |
| 03 | `03-DSH集成与回归风险.md` | 359 | 五层调用链、23 项字符串耦合、五维评级、R1–R10 回归风险、错配矩阵、规避/版本管理对比 |
| 04 | `04-AI开发环境评估.md` | 243 | `.agents`/`.codeartsdoer`/`.artifacts`/`.security` 入库矩阵、依赖锁定、SDK 声明 vs lock、可复现前置清单 |
| 本文件 | `README.md` | （本文件） | 四章汇总：结论、范围、整体状况、逐提交、质量、DSH 评估、回归风险、规避方案、场景/优缺点、方案对比、任务清单、未验证项 |

> 阅读顺序建议：先本文件把握全貌 → 需要提交级细节看 01 → 需要告警逐条看 02 附录 A → 需要协议/版本风险看 03 → 需要复现/环境门禁看 04。