# 远端服务

## 入口

| 功能 | 页面 | 实现 |
| --- | --- | --- |
| 检查更新 | 我的 → 设置 → 关于 → 刷新 | [SettingsPage](../../../../lib/presentation/me/settings_page.dart)、[MissionBookApi](../../../../lib/data/cloud/missionbook_api.dart) |
| 任务同步 | 我的 → 设置 → 数据 → 任务同步 | [MissionSyncSheet](../../../../lib/presentation/me/mission_sync_sheet.dart)、[MissionSyncService](../../../../lib/application/cloud/mission_sync_service.dart)、[DriftMissionSyncReplica](../../../../lib/data/cloud/drift_mission_sync_replica.dart) |

## 工作方式

入口随 `MISSIONBOOK_API_BASE_URL` 装配。发布版本使用 HTTPS。更新查询发送平台、架构、发布渠道和构建号。Android 使用包的 `longVersionCode`，Windows 使用 `FLUTTER_VERSION_BUILD`，Web 版本和构建号由构建参数提供。版本查询独立于任务同步。用户打开「关于」后，点刷新才会查询。下载链接交给系统浏览器。

```text
上传并同步
  → 凭据鉴权 → 拉取同账号快照与删除标记
  → 比较本地快照、最后确认的云端版本和内容摘要
      → 本机修改以基线版本提交 → 记录回执
      → 拉取变化时，在事务内重读本机版本 → 调用任务仓储 → 通知页面重查
      → 两端都修改时，保留本地副本并在结果里展示冲突
```

v1 同步独立自选任务的当前计划，允许未执行即取消。目标任务、固定排期、强制材料、执行事件、记录、助手和附件由本机工作区管理。任务进入执行或改绑目标后，其他设备仍保留最近同步的计划。远端删除遇到本机已修改的任务或关联事实时保留本机任务。

同步按设备手动发起。凭据原文留在当前弹层内，跨设备共享账号由服务端预配。工作区在首次同步时绑定服务与账号。版本基线、内容摘要和未确认请求记录在 `app_settings` 的 `cloud.missionSync.v1.` 命名空间，保持 schemaVersion 19。应用远端任务与保存已同步基线使用同一事务。写入远端前记录提交内容的摘要，响应丢失后可识别已提交的更新。服务每轮从首页开始比对，支持下一次刷新拾取本轮分页期间的其他设备变化。

同步期间恢复操作需等当前同步完成。备份文件过滤同步状态，恢复后重新绑定和比对任务版本。工作区的异步关闭流程等待正在处理的同步步骤结束，再释放数据库。
