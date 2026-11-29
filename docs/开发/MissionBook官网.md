# MissionBook 官网开发

架构边界见[官网架构](../架构/官网/README.md)。

官网是仓库同级的独立单页 Web 项目，位于 `E:\working\mission_book_website\`，不会接入 Flutter Web 的启动入口或本地数据库。

## 目录与职责

| 路径 | 职责 |
| --- | --- |
| `E:\working\mission_book_website\index.html` | 页面元信息、主题色、图标、首屏图片预加载与 Vue 挂载点 |
| `E:\working\mission_book_website\src\main.ts` | 创建 Vue 应用、加载样式并挂载单页 |
| `E:\working\mission_book_website\src\App.vue` | 页头导航、首屏、产品流程、能力卡片、获取方式与页尾；小屏菜单和滚动显现状态 |
| `E:\working\mission_book_website\src\style.css` | 和纸与墨绿令牌、布局、响应式规则、焦点样式和减少动态效果支持 |
| `E:\working\mission_book_website\public\images\` | 由和纸原型提取并压缩的标志与 WebP 插画 |
| `E:\working\mission_book_website\vite.config.ts`、`tsconfig.json` | Vue 插件与严格 TypeScript 配置 |

保持页面为一个 Vue 单文件组件：步骤和能力卡片由有类型的本地数据驱动，避免为单页站点引入路由、状态框架或远端 UI 依赖。导航通过稳定的页面锚点工作；窄屏时菜单按钮可展开，选择入口或按 Escape 关闭。装饰性滚动动效由 IntersectionObserver 渐进增强，并尊重系统减少动态效果设置。

## 本地运行

```powershell
cd E:\working\mission_book_website
npm ci
npm run dev
```

Node.js 至少为 22.12。依赖版本固定在 package.json：Vite 8.4.0、Vue 3.5.46、@vitejs/plugin-vue 6.0.11、vue-tsc 3.3.14 与 TypeScript 5.9.3。TypeScript 7.0.2 已在本机验证会与当前 vue-tsc 的内部入口解析冲突，因此暂不强行升级。

运行 npm run build 时先执行 vue-tsc 类型检查，再用 Vite 产出静态文件到 `E:\working\mission_book_website\dist\`；npm run preview 用于检查构建产物。部署目标尚未配置，本轮不包含域名、CI 或发布配置。

## 内容边界

视觉基准来自 output/website-concepts/site-02-washi/index.html。原型保留在现有目录，官网不会复制其中过时的 0.2.22 版本描述；获取区不伪造安装包下载按钮，页面明确当前没有公开的可直接下载安装包。产品能力只采用当前仓库文档与源码已说明的本地存储、计划、执行记录、材料和助手能力。此次不修改 Flutter 客户端、数据库结构、平台路由或数据同步行为。
