 MissionBook 后端架构

## 模块导航

| 领域 | 入口 | 状态 |
| --- | --- | --- |
| 设计 | [分期实施方案](设计/分期实施方案.md) | 2026-11-28 需求与实施提案，尚未实现 |
| 工程 | [工程组织与开发约定](工程/README.md) | 当前模块边界、依赖与包名 |
| 父工程 | [依赖与构建](../pom.xml) | 聚合子模块，统一 Spring Boot 4.2.0、Java 25、内部依赖版本与编译配置 |
| 启动模块 | [app](../missionbook-app/pom.xml) · [应用入口](../missionbook-app/src/main/java/chat/liuxin/missionbook/MissionBookApplication.java) | 唯一启动入口、应用配置与可执行 Jar |
| 公共模块 | [common](../missionbook-common/pom.xml) | 跨模块共享 Java 类型预留模块 |
| 存储模块 | [storage](../missionbook-storage/pom.xml) | 文件与对象存储骨架，供应商尚未接入 |
| 用户模块 | [user](../missionbook-user/pom.xml) | 用户、身份、会话与设备骨架 |
| 官网模块 | [site](../missionbook-site/pom.xml) | 网站配置、介绍与帮助内容骨架 |
| 消息模块 | [notification](../missionbook-notification/pom.xml) | 公告与用户消息骨架 |
| 软件发布模块 | [release](../missionbook-release/pom.xml) | 版本发布、更新检查与安装包骨架 |
| 备份模块 | [backup](../missionbook-backup/pom.xml) | 完整快照的上传、核验、下载与删除骨架 |
| 同步模块 | [sync](../missionbook-sync/pom.xml) | 增量复制、操作回执与冲突处理骨架 |

## 当前源码基线

当前父工程统一构建九个子模块，app 组装六个业务模块，文件存储经业务模块的依赖进入应用。已实现健康检查、统一错误响应约定（错误码、统一 JSON 与请求追踪 ID）及对应测试。账号、数据库访问、官网内容接口、公告发布、版本管理、对象存储供应商、备份、同步、AI 代理与计费仍属于规划能力。

## 当前模块结构

```text
missionbook/
├── pom.xml                         父工程，统一构建与版本
├── missionbook-app/                应用装配与唯一启动入口
├── missionbook-common/             公共错误约定
├── missionbook-storage/            存储基础能力骨架
├── missionbook-user/               用户业务骨架
├── missionbook-site/               官网业务骨架
├── missionbook-notification/       公告与消息骨架
├── missionbook-release/            版本发布骨架
├── missionbook-backup/             云备份骨架
└── missionbook-sync/               多端同步骨架
```

## 其他的还没有想好