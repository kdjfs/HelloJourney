# HelloJourney

[English](README.md) · **简体中文** · [繁體中文](README.zh-TW.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

> 输入目的地、预算和旅行偏好，HelloJourney 就能帮你制定一份可以随时调整的行程。

[代码仓库](https://github.com/kdjfs/HelloJourney) · [GPL-2.0 许可证](LICENSE)

智途星旅（HelloJourney）将地图、天气和旅行攻略融入 AI 生成的行程。你可以在 React 网页端或基于 UniApp 的微信小程序中查看规划进度，核对景点信息并调整每天的安排。后端由 Spring Boot 提供支持。

## 主要功能

- **行程规划**支持多家大语言模型服务，可结合上下文继续追问。
- **行程审核**通过原生工具调用获取数据，生成结构化 JSON，再由审核智能体拦截不符合要求的行程。
- **地图与天气**支持腾讯地图、高德地图和 Google Maps，提供天气查询、兴趣点（POI）搜索、地理编码和路线规划，服务不可用时自动切换。
- **景点照片**按高德 POI 核对景点身份，无法确认时显示固定的占位卡片。
- **行程编辑**支持跨天移动景点、撤销和重做。你可以查看 AI 提出的局部调整，再决定是否采纳。
- **知识图谱**使用 ECharts 展示目的地之间的关联。
- **交互地图**在高德深色 3D 地图上显示编号标记和信息窗，路线加载失败时提供备用方案。
- **语言与工具**支持中文、英文和日文界面，可导出行程 PNG、设置预约提醒。只读设置页不会显示密钥。
- **异步生成**通过 WebSocket 推送进度，支持单独重试失败的部分和查看历史记录。
- **多端支持**包括 React 网页端、UniApp 跨平台客户端和微信小程序。
- **开发与测试**使用 MSW 模拟接口，后端测试采用 JUnit 5 和 Mockito。

## 技术栈

| 层级 | 技术 |
| --- | --- |
| 网页端 | React 19 · TypeScript · Vite · Ant Design · ECharts · i18next |
| 后端 | Java 17 · Spring Boot 3 · WebSocket · OkHttp |
| 移动端 | UniApp · Vue 3 · TypeScript |
| AI 与数据 | DeepSeek · 兼容 OpenAI 的服务 · Tencent Maps · AMap · Google Maps |
| 测试与检查 | MSW · JUnit 5 · Mockito · Vitest · ESLint |

## 快速开始

**环境要求** JDK 17+ · Maven 3.8+ · Node.js 20+ · npm 10+

```bash
git clone https://github.com/kdjfs/HelloJourney.git
cd HelloJourney
```

**启动后端**

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

**在另一个终端中从项目根目录启动前端**

```bash
cd frontend
npm ci
npm run dev
```

前端地址为 `http://localhost:5173`，后端默认地址为 `http://localhost:8000`。请参照 [`application.yml`](backend/src/main/resources/application.yml) 中的环境变量在本地配置模型和地图服务密钥，切勿将密钥提交到 Git。

只想体验前端时，可在启动前设置 `VITE_USE_MOCK=true`，使用 MSW 模拟数据。

## 项目结构

```text
backend/   Spring Boot API、AI 任务编排、外部服务集成和 WebSocket 进度推送
frontend/  React 网页应用和支持模拟数据的 API 层
uniapp/    基于 Vue 3 的跨平台客户端和微信小程序
```

## 项目状态

项目持续开发中。调用真实的外部服务需要相应的 API 凭据。

## 线上部署

[HelloJourney](https://liufengwei.com/hellojourney/) 部署在个人域名的子路径下，访问需要身份验证。

- [`AGENTS.md`](AGENTS.md) — 供 AI 编程助手参考的架构、端口、部署命令、限制和已知问题
- [`docs/INFRA.md`](docs/INFRA.md) — 基础设施说明和故障排查表
- [`docs/DEPLOY-JOURNEY.md`](docs/DEPLOY-JOURNEY.md) — 从零开始的部署指南
- [`deploy/verify-prod.sh`](deploy/verify-prod.sh) — 在已配置 SSH 别名的环境中检查生产部署
  `ssh astrbot-server 'bash -s' < deploy/verify-prod.sh`
