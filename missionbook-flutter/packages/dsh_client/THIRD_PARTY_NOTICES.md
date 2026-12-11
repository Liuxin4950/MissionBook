# Third-party notices

`lib/` is the `dsh_client` Dart package from DSH Go, copied from upstream commit
`e62b06b75d4bdb552d570eec2e3838654fbf9f55` for the MissionBook development
mode integration. The upstream repository is licensed under GNU AGPL v3.0. Its
license text is included as `LICENSE`.

## 本地补丁

- 文件：`lib/src/carrier.dart`、`lib/src/files_api.dart`、`test/carrier_test.dart`。
- 改动：`DshHttpCarrier` 记录被 Host 以 HTTP 404 或业务错误 `METHOD_NOT_ALLOWED` 拒绝的端点，`allowsEndpoint` 据此返回 false（其余端点仍为 true）；`DshFilesApi.canReadFileBytes` 不再假设 HTTP carrier 必然支持 `workspaceFiles/readBytes`，改为读取同一观测结果。单测覆盖 404、非 404 错误、正常端点与 `METHOD_NOT_ALLOWED`。
- 原因：端点能力原先恒为 true，被拒绝的端点会被继续调用；改为根据 Host 实际响应观测端点可用性，并为 HTTP carrier 保留未观测时向前兼容的默认值。
- 日期：2026-12-07。
