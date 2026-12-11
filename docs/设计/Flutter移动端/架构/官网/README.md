# MissionBook 官网架构

> 独立的静态产品介绍站点，负责把 MissionBook 的定位、工作方法与获取边界呈现给访客；不承载 Flutter 客户端运行时或业务数据。

## 目录

| 文档 | 内容 |
| --- | --- |
| [官网开发说明](../../开发/MissionBook官网.md) | 本地运行、构建、资源来源与发布边界 |

## 模块职责

官网是仓库内独立的 Vite + Vue 3 + TypeScript 单页项目，位于仓库同级的 `E:\working\mission_book_website\`。它只负责静态内容展示和页内导航：说明“目标 → 任务 → 执行事实 → 材料 → 总结”的使用方法，展示本地优先、助手上下文和行动留痕等当前能力，并把访客引导到项目源码。

官网不负责：

- 不启动、读取或写入 MissionBook 的 Drift 数据库；
- 不复用 Flutter Web 的页面入口，也不改变浏览器预览数据隔离；
- 不伪造安装包、云同步或已经部署的下载服务；
- 不为未来账号、同步、后端或支付能力建立空接口。

## 文件地图

| 文件 | 职责 |
| --- | --- |
| [`mission_book_website/index.html`](../../../../mission_book_website/index.html) | 页面元信息、主题色、图标、首屏图片预加载和 Vue 挂载点 |
| [`mission_book_website/src/main.ts`](../../../../mission_book_website/src/main.ts) | 创建 Vue 应用并加载全局样式 |
| [`mission_book_website/src/App.vue`](../../../../mission_book_website/src/App.vue) | 单页结构、章节数据、响应式导航、滚动显现和源码入口 |
| [`mission_book_website/src/style.css`](../../../../mission_book_website/src/style.css) | 和纸视觉令牌、桌面/移动布局、焦点样式和动效降级 |
| [`mission_book_website/public/images/`](../../../../mission_book_website/public/images/) | 原型插画提取后的标志与 WebP 资源 |
| [`mission_book_website/vite.config.ts`](../../../../mission_book_website/vite.config.ts) | Vite 与 Vue 插件配置 |
| [`mission_book_website/tsconfig.json`](../../../../mission_book_website/tsconfig.json) | 严格 TypeScript 编译约束 |

## 数据流概览

```text
浏览器请求 mission_book_website/index.html
  → Vite 开发服务器或静态部署文件
  → src/main.ts 创建 Vue 应用
  → App.vue 使用本地步骤/能力数据渲染章节
  → public/images/提供静态插画
  → 页内锚点滚动 / GitHub 源码链接

与 Flutter 客户端：无运行时调用、无共享数据库、无自动同步。
```

## 陷阱与约束

- 页面产品文案必须以当前源码和现行文档为准；`output/website-concepts/site-02-washi/index.html` 仅作为视觉原型，不能把其中过时的版本号或发布状态复制到官网。
- 资源优先自托管，避免依赖外部字体、图片 CDN、跟踪脚本或第三方 UI 库；构建前必须通过 `vue-tsc` 类型检查。
- “获取”区域只能展示当前真实可用的源码或构建方式。没有公开安装包时，不得渲染虚假的下载按钮。
- 本轮只完成开发机预览和生产构建验证；域名、CI、部署缓存、移动设备和生产服务器验收属于后续发布工作。
