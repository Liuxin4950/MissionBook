# 03 DSH 集成与回归风险

- 调研对象：仓库内 `packages/dsh_client`（vendored DSH Go 客户端）+ Android 原生 PRoot/chroot 运行时安装的真实 `dsh` 引擎。
- 证据基准：2026-12-07 工作区源码（未修改源码，仅阅读）；本文引用的行号均取自当前工作区。
- 结论口径：**代码与测试可复核**的结论直接断言；**需要真机/真实 DSH 进程**才能确认的内容一律标注「未验证」。

相关证据文件：

| 角色 | 文件 |
|---|---|
| 上游说明与分层 | `packages/dsh_client/README.md`、`packages/dsh_client/THIRD_PARTY_NOTICES.md`、`packages/dsh_client/pubspec.yaml` |
| 传输 | `packages/dsh_client/lib/src/carrier.dart`、`connection.dart` |
| 协议 | `rpc.dart`、`mux.dart`、`errors.dart`、`models.dart` |
| 高层 API | `session_api.dart`、`runtime_capabilities.dart`、`dsh_go_api.dart`、`providers_api.dart`、`features_api.dart`、`engine_settings_api.dart`、`plugin_config_api.dart`、`workspace_api.dart` |
| 应用侧 | `lib/application/assistant/development_mode_controller.dart`、`development_compatibility.dart`、`development_runtime.dart`、`development_model_sync.dart`、`development_workbench.dart` |
| 原生 | `android/app/src/main/kotlin/chat/liuxin/mission_book/DevelopmentRuntime.kt`、`DevelopmentRuntimeInstallTransaction.kt`、`MaiNActivity.kt` |
| 既有记录 | `docs/架构/README.md:68`、`docs/架构/前端/助手与总结/README.md:109` |

> 注：本任务给出的项目根写作 `missionbook-flatter`，实际工作区为 `E:\working\missionbook\missionbook-flutter`，以实际工作区为准。

---

## 1. 分层结构与上游协议耦合点

### 1.1 分层

`README.md:5-14` 自述的五层与本轮源码一致：

```mermaid
flowchart TD
  A["DshCarrier（可插拔传输）"] --> B["DshHttpCarrier / DshConnection<br/>launch-token 登录、cookie、Host 覆盖、无 Origin"]
  B --> C["DshRpc<br/>call(endpoint,args) → {ok,value|error}"]
  C --> D["DshMux<br/>$events ready 握手、generations、退避、stream reopen"]
  D --> E["DshClient<br/>session/model/approval/workspace 高层 API"]
  E --> F["ChatTranscript / watch() 事件归约"]
```

每层只做一件事，越往上越依赖越具体的端点语义：

- **Carrier 层**（`carrier.dart:35-76`）只认 `call` / `openLink` / `close`，不认端点含义；`allowsEndpoint` 默认恒真（`carrier.dart:54`），`supportsUplink` 默认真（`carrier.dart:48`）。
- **HTTP 连接层**（`connection.dart`）负责 launch token → 会话 cookie（`connection.dart:325-346`）、`Host` 头覆盖（`connection.dart:689-698`）、WebSocket 升级（`connection.dart:537-574`）。**从不发送 `Origin`**（注释见 `connection.dart:196-201`），依赖 Host 的 fence 规则。
- **RPC 层**（`rpc.dart:1-70`）规定 `endpoint` 为 `<namespace>/<method>`，段字符集 `[A-Za-z0-9_$.-]`（`rpc.dart:35`），`args` 使用描述符的**精确 wire 参数名**（`rpc.dart:4-9`）。
- **Mux 层**（`mux.dart:1-29`）承载 `/api/remote.mux` 帧协议、`$events` 首帧 `ready`、`generations`、断线退避、pending 审批簿记。
- **Client 层**（`session_api.dart:171-940`）把端点名字符串与返回字段固定下来。

### 1.2 对上游协议的耦合点清单

| 耦合面 | 客户端约定 | 证据 |
|---|---|---|
| 一元调用路径 | `POST /api/<endpoint>`，body 为 `{type:"client-request", rpcId, method, payload:{args}}` | `carrier.dart:125-149` |
| 一元响应 | HTTP 200 且 `{ok:true, value?}` 或 `{ok:false, error:{code,message,details}}`；非 200 一律视为 Carrire 拒绝 | `carrier.dart:150-186`、`errors.dart:19-46` |
| 多部分响应 | `multipart/form-data` + `boundary` 参数解析二进制附件 | `carrier.dart:161-171` |
| 大响应特判 | `session/page` 且 body < 1 MiB 走同步 JSON 解析，其余大 body 进 isolate | `carrier.dart:172-176`、`carrier.dart:291-307` |
| WebSocket 路径 | `/api/remote.mux` | `mux.dart:41` |
| 流帧词表 | `open/item/end/error/cancel`，`streamId`、`value`、`error{code,message,details}` | `carrier.dart:78-110`、`carrier.dart:265-282` |
| `$events` 端点与首帧 | 字面 `$events`；首项必须 `{type:"ready", clientId, host.home}`，否则判协议失败 | `mux.dart:42`、`mux.dart:320-328`、`mux.dart:374-379` |
| `$events` 事件词表 | `emit` / `waterfall` / `cancel`；`waterfall` 内在 `event` 又分 `approval/request`、`user-questions/request` | `models.dart:1970-2017` |
| 审批回执 | `$events/result` + `{clientId, eventId, outcome}`；`decision.pass` 映射 `{kind:"next"}`，否则 `{kind:"result", value}` | `session_api.dart:680-690`、`session_api.dart:726-740` |
| 会话端点 | `session/list|create|rename|fork|prompt|cancel|modelCatalog|search|page|follow` | `session_api.dart:329-465`、`session_api.dart:673` |
| 会话控制端点 | `session/control`，兼容 0.2.2 起的 `changes` 批量形态 | `session_api.dart:903-931` |
| 权限预设 | `permissonPresets/catalog`（注意上游拼写就是 `permisson`）、`/permission <preset>` 命令 | `session_api.dart:818-853` |
| 命令执行 | `commands/execute` + `{agentId, line, submittedAttachments}`，`/compact` 用 30 分钟超时 | `session_api.dart:856-868` |
| 凭据 | `credentials/set|unset`，`ref` 必须是 POSIX 环境变量名 | `session_api.dart:807-816`、`session_api.dart:938-946` |
| 设置文档 | `settings/describe|mutate`，`providers.<route>`；pi-ai 命名空间 `llm-pi-ai` | `engine_settings_api.dart:652-676`、`providers_api.dart:10-27` |
| 插件/技能 | `pluginManager/listBundles|listPlugins|setBundleEnabled|setPluginEnabled`、`skills/list` | `development_compatibility.dart:68-76`、`features_api.dart:564-568` |
| 工作区 | `workspace/follow`、`workspaceFiles/list|read|readBytes` | `session_api.dart:903`、`workspace_api.dart:197-224` |
| 能力探测 | `GET /dsh-go/v1/runtime-capabilities`、`GET /dsh-go/v1/capabilities`，要求 `v` 是整数 | `runtime_capabilities.dart:10,191-217`、`dsh_go_api.dart:44,693-700` |
| 鉴权 | `GET /?token=<launch token>` → 303 + `Set-Cookie: dsh-auth-*`；cookie 绑定 `host:port` | `connection.dart:22-62,318-346` |
| 健康探测 | `GET /` + cookie；0.2.0-rc.2 无专用 health 端点 | `connection.dart:348-363` |

**关键判断**：上述耦合绝大多数是**字符串常量**（端点名、事件名、字段名、状态码），没有机器可读的契约文件或协商层。协议版本只体现在两个探测端点的 `v` 字段，而客户端对 `v != 1` 只返回 `null`（`runtime_capabilities.dart:191-217`），并不改变后续调用的端点集合。

---

## 2. 完整调用链（原生 → 连接 → 能力 → 会话/模型/审批）

### 2.1 时序

```mermaid
sequenceDiagram
  participant UI as 开发模式页/控制器
  participant RT as LocalDevelopmentRuntime（Dart）
  participant NAT as DevelopmentRuntime.kt
  participant DSH as dsh web 进程（PRoot/chroot）
  participant CL as DshClient

  UI->>RT: status(backend)  （2 s 超时）
  RT->>NAT: invokeMapMethod('status')
  NAT-->>RT: {installed, corrupt, runtimeVersion, dshVersion, ...}
  alt 未安装或用户点安装
    UI->>RT: install(baseUrl)
    RT->>NAT: 'install'
    NAT->>NAT: manifest-<abi>.json（内置无 → 远端下载）
    NAT->>NAT: 空间检查 → Range 续传 → 字节数 + SHA-256 校验
    NAT->>NAT: staging 解包 → InstallTransaction 原子替换 rootfs
    NAT-->>UI: 进度事件 + 安装结果
  end
  UI->>RT: start(backend)
  RT->>NAT: 'start'
  NAT->>DSH: ServerSocket(0) 选端口 + manifest.argv/env 启动 dsh web
  DSH-->>NAT: stdout 命中 tokenLine.regex
  NAT-->>UI: "http://127.0.0.1:<port>/?token=<一次性令牌>"（90 s 等待）
  UI->>CL: DshClient.connect(launchUrl)
  CL->>DSH: GET /?token=… → 303 + Set-Cookie dsh-auth-*
  CL->>DSH: WS /api/remote.mux，打开 $events
  DSH-->>CL: {type:ready, clientId, host.home}
  CL-->>UI: mux 首个 generation（readyTimeout 20 s / mux 15 s）
  UI->>CL: readRuntimeCapabilities + readDshGoBridgeCapabilities（unawaited）
  UI->>CL: watchWorkspaces() → workspace/follow
  UI->>CL: permissionPresets() → permissonPresets/catalog
  UI->>CL: listSessions() → session/list
  UI->>CL: openSession/createSession → session/follow watch
  UI->>CL: _syncModels → providerSettings / saveProvider / credentials/set / listModels / setModel
  CL->>DSH: session/prompt、session/cancel、$events/result（审批）
```

### 2.2 应用侧对应代码

- 客户端工厂：`development_mode_controller.dart:63-65` 默认 `(launchUrl) => DshClient.connect(launchUrl: launchUrl)`；测试可注入替代实现（`development_mode_controller.dart:17-18`）。
- 原生状态：`development_runtime.dart:209-216`（`status`，控制器 2 s 超时，`development_mode_controller.dart:457-460`）。
- 安装：`development_mode_controller.dart:510-549`；升级前先断客户端、停旧环境，避免在运行中的 rootfs 上替换（同文件 `520-528`）。
- 启动并连接链路：`development_mode_controller.dart:701-790`。
  1. `_runtime.start(backend)` 得 loopback URL（`714-718`）；
  2. `_connectClient(launchUrl)`（`737`）；
  3. 用 generation 丢弃迟到连接（`738-741`）；
  4. 能力探测**独立启动**，失败只降级（`745-746`、`792-849`）；
  5. 工作区先订阅再等首帧，4 s 上限（`747-748`、`1173`）；
  6. 权限预设（`751-768`），首次只取 DSH 默认或更保守的 `workspace-write/read-only`，绝不自动 `danger-full-access`（`development_mode_controller.dart:31-48`）；
  7. 会话列表与打开（`769-776`），会话快照等 12 s（`1269`）；
  8. 模型同步在 `_subscribeToSession` 内触发（`1300` 附近 → `_syncModels`，实现见 `1700-1800`）。
- 能力快照：`readConnectionCapabilities` 两个端点各自 try/catch，只返回 `null` 不抛（`development_mode_controller.dart:795-819`），再组装 `DevelopmentFeatureSupport.fromClient`（`833-837`）。
- 审批：`answerApproval`（`development_mode_controller.dart:1426-1444`）用 `_answeringApprovals` 集合防重复提交，失败清标记并保留错误；底层 `respondHostEvent` 对「无活动事件流」最多重试 2 次（`session_api.dart:726-740`）。
- 断开：`disconnect` → `_invalidateConnectionOperations` 递增四类 generation（`development_mode_controller.dart:1529-1565`），确保迟到结果被丢弃。

### 2.3 版本分类在链路中的实际作用

`compatibility` 由 `classifyDshVersion(runtimeStatus.dshVersion)` 得到（`development_mode_controller.dart:212-213`），但使用点只有设置页的图标与文案（`lib/presentation/assistant/settings/development_mode_settings_page.dart:284-293`）。**没有**任何连接、能力、写操作或审批因「较新/较旧/未知」被阻断。这是**有意的宽容**（未知不阻断基本聊天，`development_compatibility.dart:40-42`），但也是回归风险放大的点：版本错配时用户只看到一行提示。

---

## 3. 可靠性 / 通用性 / 稳定性 / 兼容性 / 可维护性评估

### 3.1 可靠性

| 项 | 结论 | 证据 |
|---|---|---|
| 重连退避 | 指数式上限 + 50–100% 抖动，最后一步重复：0.5/1/2/4/8/10 s；`_attempt` 在 ready 时归零 | `mux.dart:81-88`、`mux.dart:444-460`、`mux.dart:381-383` |
| 会话流恢复 | `watch()` 在 socket 丢失后重开 `session/follow`；连续 6 次无快照才结束；401/403 等下一次登录 | `session_api.dart:1006-1138` |
| 超时矩阵 | HTTP 连接 10 s / 请求 120 s；mux ready 15 s；`DshClient.connect` ready 20 s；`connectCarrier` 30 s；原生启动等 token 90 s；下载连接 20 s / 读 60 s；工作区首帧 4 s；会话快照 12 s；上传 10 min | `connection.dart:208-209`、`mux.dart:78-80`、`session_api.dart:209,247`、`DevelopmentRuntime.kt:371-372,779-781`、`development_mode_controller.dart:1173,1269`、`session_api.dart:525` |
| 审批幂等 | pending 以 `eventId` 记账，重连后同 id 重投；客户端应答后 `resolvePendingRequest` 本地移除；重试只针对「事件流已换代」的 stale 错误 | `mux.dart:236-239,401-411`、`session_api.dart:726-740` |
| 监听遗漏 | watch 对 `hostRequestGrace=3 s` 内未回传的已转发请求补发 `cancel`，防止 UI 永久挂起 | `session_api.dart:74,1071-1089` |
| token 生命周期 | launch token 每次 `dsh web` 进程启动即变，且只接受 `GET /`；cookie 是绑定 `host:port` 的 bearer，默认 30 天，签名密钥在 `$DSH_HOME/.credentials.yaml` | `connection.dart:22-31,318-334`、`development_compatibility.dart` 无关 |
| token 是否落盘 | **不落盘**：app 侧只在内存持有 `launchUrl`/cookie；`lib/application/assistant` 下无任何 cookie/launchUrl 存储调用 | `development_runtime.dart:261-334`、`development_mode_controller.dart:714-737`；全目录检索 `cookie|launchUrl` 无 save/write |
| 错误分类 | Host 决策保留 `code`（含 `gateway/*`、`session/*`、`credential/*`）；HTTP 状态码分类 401/403/404/415；transport/protocol/carrier-lost 分开 | `errors.dart:19-105`、`carrier.dart:150-159` |
| 400+ 断线可读性 | ready 超时、`$events` 非 ready 首帧、非法帧分别用 4001/4002/4003 关闭码，便于诊断 | `mux.dart:330-336,415-419`、`carrier.dart:222-258` |

**风险点**：

1. 能力探测 `unawaited`（`development_mode_controller.dart:746`），首次进入会话可能在工作台/技能已加载后才拿到能力，代码靠「工作台已打开则重读」兜底（`842-844`），但不是强一致。
2. 工作区首帧只等 4 s（`1173-1178`），超时后继续 `createSession`，可能落到 `dsh web` 进程 cwd 而非预期工作区；后续 `workspace/follow` 才纠正。
3. `DshConnection.close` 不等待后台读，`_backgroundReads` 仅置空（`connection.dart:233-239,576-580`）；长期切连接时可能留下短暂侦听。

### 3.2 通用性

- 单传输（本机 HTTP）是**刻意设计**而非缺口；Carrier 抽象的价值是复用 `DshMux` 的「重连、generations、watch resync」（`README.md:31`）与测试用 in-memory carrier，并非为跨机远程预留。
- `package:dsh_remote` 是 vendored 上游 DSH-Go 的 carrier 示例（`README.md:22-23`，本工作区不存在），本项目**无跨机远程设计**；应用只需本机 HTTP carrier，连接 Android 本机 PRoot/chroot 中的 loopback 服务。
- 能力探测硬限定 HTTP carrier，其他 carrier 直接抛 `runtime-capabilities/transport-unavailable`（`runtime_capabilities.dart:249-256`）。
- 平台通用性由 `supported` 控制；无原生通道的平台不订阅进度、不启动（`development_mode_controller.dart:429-443`）。

### 3.3 稳定性

- 迟到结果防覆盖：连接、能力、会话、工作区、工作台、模型同步均有 generation 或 `identical(client)` 判定（`development_mode_controller.dart:738-741,827-832,876-889,1255-1260,1700-1710`）。
- `dispose()` 全量清订阅、关客户端、停进程（`development_mode_controller.dart:2000-2035`）。
- 引擎进程侧的收尾：先 `SIGTERM` `dsh`，再回收 PRoot；pid 文件与 cmdline 双重校验防误杀（`DevelopmentRuntime.kt:399-470`）。
- 稳定性弱点主要在**进程与安装**：`rootfs.previous` 在提交成功后被立即删除（见 §4.4），没有「上一版可回退」的长期保留。

### 3.4 兼容性

- 版本区间 `>=0.2.0 <0.3.0`，按 `major.minor.patch` 判断，预发布不改变区间（`development_compatibility.dart:6-26`）。
- 分类只用于展示（见 §2.3），不门禁。
- 兼容**退路**来自「未知字段丢弃、畸形条目丢弃」的解析风格：`HostEvent.fromFrame` 对未知事件保留 `UnknownHostEvent(raw)`（`models.dart:1970-2017`），`parseFollowFrame` 对未知帧给 `UnknownFrameEvent`（`models.dart:2098-2116`），`DshGoContributions.fromJson` 对缺失插件返回 null 并过滤（`dsh_go_api.dart:482-494`）。这能抗「加字段」，不能抗「改字段/改语义」。
- 有一个明确的历史漂移样本：`session/control` 在 0.2.2 改成一次提交批量 `changes`，客户端保留双形态解析（`session_api.dart:918-931`）。这说明**同一 0.2 线内也发生过 schema 变更**。

### 3.5 可维护性

- vendored：`pubspec.yaml:2-8` 明确 `publish_to: none`、`version: 0.1.0`；应用以 path 依赖引入（根 `pubspec.yaml:27-28`）。
- 上游锚点只有一句 commit：`THIRD_PARTY_NOTICES.md:3-5`（`e62b06b75d4bdb552d570eec2e3838654fbf9f55`，AGPL v3）。
- 没有上游同步脚本、没有 `UPSTREAM.md`、没有端点清单/契约快照，也没有子模块或 `dart pub` 版本线索。
- 测试分层存在：fixtures、fake DSH host、in-memory carrier、live（`README.md:41-46`；`test/client_test.dart:35-56`、`test/live_dsh_go_test.dart:11-26`）。应用侧只有 `DevelopmentModeController` 单测，用 `_FakeClient extends DshClient`（`test/application/assistant/development_mode_controller_test.dart:123-147,459-496`），**没有 fake carrier 级别**的端到端回放。

---

## 4. DSH 版本更新导致缺陷或功能直接失效的回归风险面

### 4.1 风险表

| # | 上游变化类型 | 影响面 | 客户端当前应对 | 严重度 | 证据 |
|---|---|---|---|---|---|
| R1 | 端点新增/删除/改名/改签名（`session/list`、`permissionPresets/catalog`、`commands/execute` 等） | 对应功能直接失效；核心会话端点失效=无法聊天 | 无协商、无白名单、无版本到端点映射；错误只显示 `DshRemoteException.message` | **高** | `session_api.dart:329-465,818-868`；`development_compatibility.dart:62-97` |
| R2 | `$events` 帧/握手变化（ready 字段、首帧顺序、`waterfall` 结构） | 连接被判协议失败，或审批/问题不再上浮 | 首帧非 `ready` 即关闭 4003；`ready` 只读 `clientId`、`host.home` | **高** | `mux.dart:356-379`、`models.dart:1973-2003` |
| R3 | 鉴权/重定向变化（cookie 名、`303`、`Host` fence、token 位置） | 完全无法登录 | `dsh-auth-` 前缀、`303/302`、`GET /`、无 `Origin` 全部写死 | **高** | `connection.dart:318-346,537-574,689-698` |
| R4 | 能力探测字段缺失或版本号变化 | 功能降级判断失真 | `v != 1` → `null`；`FeatureSupport` 依赖 `supportsEndpoint`，但 HTTP carrier 恒为 true | **中高** | `runtime_capabilities.dart:191-217`；`carrier.dart:54`；`development_compatibility.dart:62-97` |
| R5 | 模型/provider 配置协议变化（`settings/mutate` 路径、`llm-pi-ai` 命名空间、`reasoningEfforts`、`credentials/set`） | 模型同步失败、Key 写入失败，会话回退默认模型 | `_modelWarning` + `_modelsDirty` 保留重试；`_providerMatches` 只比较 6 个字段 | **中** | `providers_api.dart:10-27`；`development_mode_controller.dart:1730-1800,1885-1905` |
| R6 | 插件/技能 API 改名或包名作用域变化 | 工作台为空/分组错误 | 端点缺失一律按支持；官方判定用 `@deepseek-ai/` 前缀 | **中低** | `development_workbench.dart:142-143`、`development_compatibility.dart:68-76` |
| R7 | 权限预设枚举增删/改名/默认值变化 | 预设标签显示原始值；默认预设可能不被识别 | 标签硬编码 5 项；首连只接受 `dshDefault` 且排除 `danger-full-access`，再退 `workspace-write/read-only` | **中低** | `development_mode_controller.dart:21-48,752-768` |
| R8 | 上传路由/大小上限变化 | 大文件被客户端拒绝 | 流式 404 后置位 `_streamedUploadMissing`；内联上限 30 MiB 硬编码 | **低** | `session_api.dart:479-548` |
| R9 | HTTP 状态码语义变化（401/403/404/415） | 错误提示误导，恢复动作错误（该重启却提示重试） | 状态码 → 固定中文文案 | **低** | `errors.dart:48-65`；`development_mode_controller.dart:1955-1980` |
| R10 | 事件字段改名（如审批的 `toolName`/`reason`/`displayReason`） | 审批 UI 信息不全，但 `raw` 仍保留 | 只解析已知字段，其余进 `raw` 未展示 | **中低** | `models.dart:1026-1060` |

### 4.2 vendored 代码的漂移风险

- 客户端是**复制**而非依赖：`THIRD_PARTY_NOTICES.md:3-5` 记录来源 commit，`pubspec.yaml:8` `publish_to: none`。因此：
  - `dart pub upgrade` 永远拿不到上游修复；
  - 上游修一个端点或一个帧语义，本仓库必须人工 diff + 复制；
  - 没有同步脚本 → 漂移量不可见，越久越难移植；
  - AGPL v3（`LICENSE`/`LICENSE`、`THIRD_PARTY_NOTICES.md:4`）意味着分发需保持合规，改造后回馈路径也要想清楚。
- 同时引擎是**滚动安装**的（见 §4.3），于是形成「客户端冻结 + 引擎前进」的组合，风险方向单一但持续放大。

### 4.3 运行时安装包如何固定/校验

| 环节 | 现状 | 证据 |
|---|---|---|
| 清单来源 | `manifest-<abi>.json` 优先用内置资产，否则 `downloadJson("$base/manifest-$abi.json")` | `DevelopmentRuntime.kt:118,156,729-735` |
| 内置资产 | 实际只有 `assets/development_runtime/licenses/*.txt`，**没有 manifest 与归档** → `bundledManifest` 恒 `null`，每次安装都需在线 | 目录实测；`DevelopmentRuntime.kt:729-735` |
| 下载地址 | Dart 侧默认 `https://github.com/Liuxin4950/MissionBook/releases/download/development-runtime`，**滚动 tag，不是版本号** | `development_runtime.dart:195-200` |
| 完整性 | `schema==1` 且 `abi==deviceAbi`；`rootfsSha256` 64 位十六进制；`rootfsBytes` ∈ 1..1.5 GiB | `DevelopmentRuntime.kt:653-663` |
| 续传 | `Range: bytes=<existing>-`；若服务器回 200 则丢弃分片从头下载 | `DevelopmentRuntime.kt:789-797` |
| 终检 | 字节数相等 + 下载文件 SHA-256 相等才改名完成 | `DevelopmentRuntime.kt:811-816`；内置归档同样校验 `767-769` |
| 版本记录 | 装完写 `rootfs.version` + `manifest.json`；`installed` 要求 `manifest.version == rootfs.version` 且 `dsh`/`node` 可执行 | `DevelopmentRuntime.kt:75-95`；`InstallTransaction.kt:41-77` |
| 升级判断 | `updateAvailable = installedVersion != manifest.version`，**纯字符串不等**，没有升降级语义 | `DevelopmentRuntime.kt:121-128`；`development_runtime.dart:352-359` |
| 回滚 | 仅安装事务内回滚；提交成功后 `rootfs.previous` 立即删除 | `InstallTransaction.kt:89-94,121-158` |
| 客户端/引擎版本关系 | 客户端在 APK 内固定；引擎版本只由远端清单决定，`classifyDshVersion` 只做展示 | §2.3 |

**结论**：安装包**内容**校验很强（大小 + SHA-256 + 事务回滚），但**版本选择**几乎不设防：滚动 tag 可被替换内容、清单无签名（只靠 HTTPS 与 GitHub 发布通道），且安装成功后不保留上一版。

### 4.4 「客户端旧、引擎新/旧」错配矩阵

同一 ABI 只有一份 `rootfs`（`DevelopmentRuntime.kt:75-110`、`InstallTransaction.kt:54-94`），不能双版本并存。可能的组合：

| 组合 | 成因 | 预期表现 | 是否有保护 |
|---|---|---|---|
| 旧客户端 + 旧引擎（0.2.x） | 从未升级引擎 | 已验证路径，最稳 | 有（已验证区间） |
| 旧客户端 + 新引擎（0.3.x） | 滚动 tag 已指向新运行时 | R1/R2/R3 任一命中即断或功能缺失；未命中则基本可用但提示「较新未验证」 | 仅提示，不门禁（§2.3） |
| 新客户端 + 旧引擎（0.2.0 及以下） | 用户更新 APK 未更新引擎（`updateAvailable` 只提示） | 新端点 404 → 对应功能失效；核心端点向后兼容时仍可聊天 | 仅提示「较旧」 |
| 新客户端 + 新引擎 | 正常升级 | 取决于 vendored commit 是否先跟上 | 无自动化约束 |

---

## 5. 规避方案

### 5.1 方案表

| 维度 | 措施 | 落地位置 | 验收方式 |
|---|---|---|---|
| 兼容性测试矩阵 | L1 fixtures（JSON 帧、清单）→ L2 fake carrier/in-memory（`$events`、follow、approval）→ L3 契约快照（端点名、事件名、字段名 golden）→ L4 live（`DSH_LIVE_URL` / `DSH_GO_LIVE_URL`） | 沿用 `packages/dsh_client/test/` 分层（`test/fixtures`、`test/support/fake_dsh.dart`、`live_*_test.dart`）；补齐应用侧 fake **carrier** 测试，替代现在的 `_FakeClient` 直替 | `dart test -x live` 全绿；契约 golden diff 为空；live 测试在目标 DSH 版本通过 |
| 适配层设计 | ① 能力探测优先：`FeatureSupport` 不再信任恒真的 `supportsEndpoint`（`carrier.dart:54`），改为「探测结果 ∨ 端点探测 404 结果」；② 端点白名单降级：维护 `endpoint → minVersion` 表，调用前过滤；③ 协议版本协商：连后读 `runtime-capabilities.v` / `dsh-go/v1` 的 `v`，存入诊断并在 `DshClient` 暴露 `protocolMajor` | `development_compatibility.dart`（新增能力判定）、`runtime_capabilities.dart`、`dsh_go_api.dart`、`development_mode_controller.dart:795-849` | 单测模拟「能力缺失但端点可用/不可用」两态；注入 404 端点验证降级而不抛到 UI |
| 依赖锁定 | vendored commit 固定（已 pin `e62b06b7`）+ 扩充 `THIRD_PARTY_NOTICES.md`（记录验证的 DSH 版本号与验证日期）+ 生成 `dsh_client_contract.json`（端点/事件/字段清单的哈希）+ 升级 checklist（diff 常量、握手、状态码、跑三相测试） | `packages/dsh_client/` 根 | checklist 每项打勾；契约哈希与源码一致 |
| 回滚机制 | ① 保留 `rootfs.previous` 直到下次**成功启动**再清（改 `InstallTransaction.commit` 的末段）；② 增加显式 `rollback()` 通道；③ 若要双版本并存：`rootfs.<version>` + 指针文件 | `DevelopmentRuntimeInstallTransaction.kt:89-94`、`DevelopmentRuntime.kt`、`MaiNActivity.kt` 方法通道 | 人为破坏新版本后能一键回旧版并成功启动 |
| 灰度与回归门禁 | CI 加 `dart test -x live` + 契约测试 + 清单解析测试；发布前用**旧版客户端**对新引擎跑 contract；远端清单增加 `minClientVersion` 字段，客户端按 semver 比较，超出范围时禁用「完全访问」等高风险写入并要求显式确认升级 | 根 `pubspec.yaml` 脚本、`DevelopmentRuntime.kt:653-696`、`development_mode_controller.dart` | CI 红灯即阻断；`minClientVersion` 缺失时按「未知」保守降级 |

### 5.2 补充：版本固定建议

1. 发布侧把 `releases/download/development-runtime` 滚动 tag 改为不可变版本 tag（如 `development-runtime-v0.2.1-rc.2`），Dart 默认地址指向该 tag；`checkUpdate` 再读「latest」tag 作为提示。
2. 清单增加 `dshVersion`（已有）之外再写入 `clientVerified` 或 `minClientVersion`，让「客户端旧 + 引擎新」可被机器判定。
3. 内置清单/归档（`bundledManifest`）当前为空；若要离线首装，必须在构建期把 `manifest-<abi>.json` 与 `rootfs-*.tar.gz.bin` 打入 assets，并保证与远端同一哈希。

---

## 6. 适用场景、实际应用表现、优缺点与方案对比

### 6.1 适用场景

- Android 真机、需要 DSH 全量能力：会话、模型目录、provider、插件 bundle、技能、工作区文件、审批与问题、实时 `watch()`。
- 可联网下载运行时的设备（当前内置清单缺失，离线首装不可用）。
- 不适合：Windows/web（无原生通道，控制器直接 `supported=false`）、跨机多端共享引擎（不在本项目设计范围）。

### 6.2 实际应用表现（按既有记录，区分已验证/未验证）

**已有记录（可追溯）**：

- `docs/架构/README.md:68`：记录「安装器支持清单进度、磁盘空间检查、Range 断点续传、取消、失败清理和更新检查」「Flutter 只接收进度和 loopback 地址，不展示或记录临时令牌」「连接后读取 RuntimeCapabilities / DshGoBridgeCapabilities / supportsEndpoint，形成 DevelopmentFeatureSupport」「已验证范围 `>=0.2.0 <0.3.0`」。
- `docs/架构/前端/助手与总结/README.md:109`：记录兼容分类与区间的设计意图。
- `docs/设计/离线语音.md:98`：记录「真实下载 239549735 字节、SHA-256 校验通过」——**注意该记录属于语音运行时，不是 DSH 引擎**，不能直接当作 DSH 安装验收。

**可复核（测试）**：

- `test/application/assistant/development_compatibility_test.dart` 覆盖 0.2.x 已验证、0.3.0 较新、空值/非法值未知。
- `test/application/assistant/development_mode_controller_test.dart` 覆盖：安装不自动连接/连接参数真正启动（`655-691`）、更新检查返回版本（`829-842`）、能力读取失败只降级（`1105-1133`）、断开后迟到响应不覆盖（`1134-1270`）、脱敏保留版本与错误码（`1015-1057`）、无连接读工作台给可读错误（`1272-1287`）。
- `packages/dsh_client/test/client_test.dart` 使用 fake DSH host + 真 HTTP/WS 栈（`support/fake_dsh.dart`），`live_dsh_go_test.dart` 需要 `DSH_GO_LIVE_URL`。

**未验证（必须显式标注）**：

1. DSH 0.2.1-rc.2 / 0.2.0-rc.2 真机端到端（登录 → 会话 → prompt → 审批 → 模型切换）。
2. 真机安装 0.2.x 运行时的成功记录（本仓库审查目录内无 DSH 安装验收文档）。
3. 断线重连后的 `session/follow` resync 与审批重投在真机的实际表现。
4. 0.3.x 引擎与本客户端的实际行为（目前只验证了「版本分类」这一纯函数）。
5. provider 写入 / 凭据清理在真实 DSH 设置文档中的最终状态。
6. 脱敏对 cookie 值、`apiKeyEnv` 引用文本的覆盖。

### 6.3 优缺点

| 优点 | 缺点 |
|---|---|
| 分层清晰，`$events`/generations/resync 复用，新增 carrier 成本低 | 端点/事件/字段全为字符串常量，无契约与协商 |
| 安装包内容校验强（大小 + SHA-256 + 事务回滚 + Range 续传） | 版本选择不设防（滚动 tag、无签名、升级判定仅字符串不等） |
| token 只走内存，cookie 绑定 authority，错误文本脱敏 | 能力探测在 HTTP carrier 恒真，降级判断失真 |
| 大量 generation 判定防迟到结果覆盖 | 提交后不留上一版，缺回滚与双版本并存 |
| 测试分层完整（fixture / fake host / live） | vendored 无同步机制；应用层无 fake carrier 级回放 |

### 6.4 集成方案对比

| 方案 | 可行性（本仓库证据） | 优点 | 风险/注意事项 |
|---|---|---|---|
| **当前：vendored `dsh_client` + 原生安装引擎** | 已落地（`pubspec.yaml:27-28`、`development_runtime.dart`、`DevelopmentRuntime.kt`） | 构建自包含、无 pub 网络依赖、可自由改 | 与上游漂移不可见；升级靠人工；AGPL 分发合规 |
| 跨机远程 carrier（上游示例） | **不在本项目范围**：`packages/` 无 `dsh_remote`，README 只作上游示例（`README.md:22-24`） | 无（本项目目标为本机回环） | 需自建隧道、端到端鉴权、延迟与可用性；本机传输替换（Unix socket/端口转发）为可选 |
| 原生 Node 子进程（不经 PRoot） | 未实现；当前启动强依赖 rootfs 内 `usr/local/bin/dsh` 与 `opt/node/bin/node`（`DevelopmentRuntime.kt:78-95`） | 少一层路径翻译 | Android 直接跑 Node 受 SELinux/ABI 限制；需重做启动器 |
| 纯 Dart `agent_core` 直连模型 API | 仓库已有 `packages/agent_core`（`pubspec.yaml:25-26`） | 无引擎、无安装、无版本错配 | 失去 DSH 的会话/工具/技能/审批/工作区能力；两套状态源 |
| 改用 pub 发布包 | 当前 `publish_to: none`（`pubspec.yaml:8`） | 升级可追踪、可 `pub upgrade` | 需上游同意发布与版本策略；本仓库需放弃本地修改或改为 PR 上游 |
| fork 上游仓库 | 未做 | 可提 PR、可持续合并 | 维护双仓与发布流程成本高 |
| git submodule 引入上游 | 未做 | pin commit 明确、diff 直观 | 构建需 `submodule update`；Android 构建链路与离线构建更复杂 |

### 6.5 版本管理方案对比

| 方案 | 可见性 | 升级成本 | 构建约束 | 适用判断 |
|---|---|---|---|---|
| vendored（现状） | 低（只有一句 commit 说明） | 高（人工 diff 全量复制） | 无（自包含） | 短期可用，需补契约与清单 |
| fork | 中（可看 PR/commit） | 中（merge 上游） | 需维护远端 | 长期想跟上游时选 |
| 上游 pub 依赖 | 高（semver） | 低（`pub upgrade`） | 需上游发布 | 最理想，但不可控 |
| submodule | 高（pin commit） | 中（bump + 跑测试） | 需子模块初始化 | 团队多仓协作时选 |

---

## 7. 结论与优先级建议

**结论**：当前集成的**内容完整性**（下载、SHA-256、事务替换、断点续传）做得扎实；**协议一致性**靠 vendored 代码人工对齐，**版本一致性**只靠一行设置页提示。因此「DSH 版本更新导致缺陷或功能直接失效」的主风险不在下载/安装，而在：

1. 端点/事件/握手字符串与上游漂移（R1–R3，高）；
2. 能力探测在 HTTP carrier 恒真导致降级失效（R4，中高）；
3. 客户端冻结与引擎滚动升级的错配，以及没有可回退的上一版（§4.3–4.4）。

**建议顺序**：

- **P0**：修正 `FeatureSupport` 的能力判定，不再以 `supportsEndpoint`（恒真）作为「端点可用」的唯一依据；补应用层 fake carrier 端到端测试。
- **P0**：把运行时下载地址从滚动 tag 改成不可变版本 tag，并在清单中写入客户端最低版本；客户端做 semver 比较，超出已验证范围时**阻断高风险写操作**（保留基本聊天）。
- **P1**：`InstallTransaction` 提交后保留 `rootfs.previous` 至下次成功启动，并提供一键回退通道；补「旧客户端 × 新引擎」契约测试门禁。
- **P1**：生成并纳入版本控制的 `dsh_client_contract.json`（端点、事件、字段、状态码），CI 校验源码与契约一致。
- **P2**：扩充脱敏正则（cookie `v1.*`/`dsh-auth-*`、`apiKeyEnv` 引用值、`Authorization` 非 Bearer 形式），并确认 `probe --record` 轨迹文件不落敏感值。
- **P2**：补齐 `THIRD_PARTY_NOTICES.md` 中的验证版本与验证日期，并明确 AGPL 合规流程。

---

## 附：本文证据索引（行号）

- 分层/端点/帧：`packages/dsh_client/README.md:3-14,26-39`；`carrier.dart:35-110,114-197,199-307`；`mux.dart:41-104,220-232,320-337,346-460,474-594`；`rpc.dart:1-70`；`errors.dart:19-105`。
- 鉴权/cookie/native 启动：`connection.dart:22-62,66-85,196-222,318-363,537-580,689-743`；`DevelopmentRuntime.kt:44,75-128,146-247,285-392,399-470,495-507,653-711,729-770,779-830`；`DevelopmentRuntimeInstallTransaction.kt:6-19,41-94,121-158`。
- 高层 API 与能力：`session_api.dart:171-257,299,329-465,673-740,818-868,903-931,941-1200`；`runtime_capabilities.dart:10,191-217,238-272`；`dsh_go_api.dart:42-48,482-494,686-700`；`providers_api.dart:1-27,499-586`；`models.dart:1026-1060,1424-1448,1970-2017,2098-2116`。
- 应用与版本：`development_mode_controller.dart:17-65,212-213,429-468,510-582,701-849,1081-1091,1173,1269,1426-1444,1529-1565,1700-1800,1930-2000`；`development_compatibility.dart:6-48,49-107,111-132,134-210`；`development_runtime.dart:195-335,337-383`；`development_workbench.dart:142-143,258-344`；`development_model_sync.dart:63-107`。
- 记录：`docs/架构/README.md:68`；`docs/架构/前端/助手与总结/README.md:109`；`docs/设计/离线语音.md:98`。
- 测试：`packages/dsh_client/test/client_test.dart:6,35-56`；`test/live_dsh_go_test.dart:11-26`；`test/application/assistant/development_compatibility_test.dart`；`test/application/assistant/development_mode_controller_test.dart:123-147,459-496,655-691,829-842,1015-1057,1105-1133,1134-1270,1272-1287`。