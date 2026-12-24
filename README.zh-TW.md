# HelloJourney

[English](README.md) · [简体中文](README.zh-CN.md) · **繁體中文** · [日本語](README.ja.md) · [한국어](README.ko.md)

> 輸入目的地、預算和旅遊偏好，HelloJourney 就能幫你規劃一份可隨時調整的行程。

[程式碼儲存庫](https://github.com/kdjfs/HelloJourney) · [GPL-2.0 授權條款](LICENSE)

智途星旅（HelloJourney）將地圖、天氣和旅遊指南融入 AI 產生的行程。你可以在 React 網頁版或以 UniApp 開發的微信小程式中查看規劃進度、核對景點資訊，並調整每天的安排。後端採用 Spring Boot。

## 主要功能

- **行程規劃**支援多家大型語言模型服務，可依據先前的對話繼續提問。
- **行程審核**透過原生工具呼叫取得資料，產生結構化 JSON，再由審核代理程式攔截不符合要求的行程。
- **地圖與天氣**支援騰訊地圖、高德地圖和 Google Maps，提供天氣查詢、興趣點（POI）搜尋、地理編碼和路線規劃，服務無法使用時會自動切換。
- **景點相片**依高德 POI 核對景點，無法確認時會顯示固定的預設圖卡。
- **行程編輯**可將景點移至其他日期，也能復原和重做。你可以先查看 AI 提出的局部調整，再決定是否採用。
- **知識圖譜**使用 ECharts 呈現目的地之間的關聯。
- **互動式地圖**在高德深色 3D 地圖上顯示編號標記和資訊視窗，路線載入失敗時提供備用方案。
- **語言與工具**提供中文、英文和日文介面，可將行程匯出為 PNG、設定預約提醒。唯讀設定頁面不會顯示金鑰。
- **非同步產生行程**時透過 WebSocket 更新進度，可單獨重試失敗的部分及查看歷史紀錄。
- **跨平台支援**涵蓋 React 網頁版、UniApp 跨平台應用程式和微信小程式。
- **開發與測試**使用 MSW 模擬 API，後端測試採用 JUnit 5 和 Mockito。

## 技術架構

| 層級 | 技術 |
| --- | --- |
| 網頁版 | React 19 · TypeScript · Vite · Ant Design · ECharts · i18next |
| 後端 | Java 17 · Spring Boot 3 · WebSocket · OkHttp |
| 行動版 | UniApp · Vue 3 · TypeScript |
| AI 與資料 | DeepSeek · 相容於 OpenAI 的服務 · Tencent Maps · AMap · Google Maps |
| 測試與檢查 | MSW · JUnit 5 · Mockito · Vitest · ESLint |

## 快速開始

**環境需求** JDK 17+ · Maven 3.8+ · Node.js 20+ · npm 10+

```bash
git clone https://github.com/kdjfs/HelloJourney.git
cd HelloJourney
```

**啟動後端**

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

**另開終端機，從專案根目錄啟動前端**

```bash
cd frontend
npm ci
npm run dev
```

前端網址為 `http://localhost:5173`，後端預設網址為 `http://localhost:8000`。請參照 [`application.yml`](backend/src/main/resources/application.yml) 中的環境變數，在本機設定模型和地圖服務的金鑰，切勿將金鑰提交至 Git。

若只想試用前端，可在啟動前設定 `VITE_USE_MOCK=true`，使用 MSW 模擬資料。

## 專案結構

```text
backend/   Spring Boot API、AI 任務協調、外部服務整合和 WebSocket 進度更新
frontend/  React 網頁應用程式和支援模擬資料的 API 層
uniapp/    以 Vue 3 開發的跨平台應用程式和微信小程式
```

## 專案狀態

專案持續開發中。呼叫實際的外部服務需要對應的 API 憑證。

## 線上部署

[HelloJourney](https://liufengwei.com/hellojourney/) 部署於個人網域的子路徑下，存取時需要驗證身分。

- [`AGENTS.md`](AGENTS.md) — 供 AI 程式設計助手參考的架構、連接埠、部署指令、限制和已知問題
- [`docs/INFRA.md`](docs/INFRA.md) — 基礎設施說明與疑難排解表
- [`docs/DEPLOY-JOURNEY.md`](docs/DEPLOY-JOURNEY.md) — 從頭開始的部署指南
- [`deploy/verify-prod.sh`](deploy/verify-prod.sh) — 在已設定 SSH 別名的環境中檢查正式環境的部署狀態
  `ssh astrbot-server 'bash -s' < deploy/verify-prod.sh`
