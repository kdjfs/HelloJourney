# HelloJourney

**English** · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

> A full-stack AI travel planning workspace for turning a destination, budget, and preferences into an actionable itinerary.

[Repository](https://github.com/kdjfs/HelloJourney) · [GPL-2.0 License](LICENSE)

HelloJourney combines a React web client, a Spring Boot service, and a UniApp / WeChat mini-program client. It is designed as a real product workflow: model output is enriched with map data, weather, travel content, structured POIs, and live task progress.

## Why it is interesting

- **AI itinerary planning** with multi-provider LLM support and context-aware follow-up chat.
- **Agentic pipeline**: native tool calling, structured JSON output, and a Review Agent that blocks invalid plans.
- **Real integrations** for Tencent Maps, AMap, Google Maps, weather, POI search, geocoding, and route planning — with automatic provider fallback.
- **Verified attraction photos** via AMap POI identity matching; deterministic placeholder cards when nothing is verified.
- **Editable itinerary workspace** with undo/redo, cross-day moves, and AI-proposed partial replan change sets you can apply or reject.
- **Knowledge graph view** built with ECharts for exploring destinations and relationships.
- **Interactive itinerary map** (dark 3D AMap) with numbered markers, info windows, and route fallbacks.
- **zh / en / ja i18n**, itinerary PNG export, reservation reminders, and a read-only settings page that never exposes secrets.
- **Async generation pipeline** with WebSocket progress updates, retryable sections, and history.
- **Multi-client delivery** across React Web, UniApp, and WeChat mini-program.
- **Mock-first development** with MSW, plus backend tests with JUnit 5 and Mockito.

## Stack

| Layer | Technologies |
| --- | --- |
| Web | React 19 · TypeScript · Vite · Ant Design · ECharts · i18next |
| Service | Java 17 · Spring Boot 3 · WebSocket · OkHttp |
| Mobile | UniApp · Vue 3 · TypeScript |
| AI / Data | DeepSeek · OpenAI-compatible providers · Tencent Maps · AMap · Google Maps |
| Quality | MSW · JUnit 5 · Mockito · Vitest · ESLint |

## Quick start

Requirements: JDK 17+, Maven 3.8+, Node.js 20+, and npm 10+.

```bash
git clone https://github.com/kdjfs/HelloJourney.git
cd HelloJourney
```

Start the service:

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

Start the web client in another terminal:

```bash
cd frontend
npm ci
npm run dev
```

The web client runs at `http://localhost:5173` and the service defaults to `http://localhost:8000`. See [`application.yml`](backend/src/main/resources/application.yml) for the environment variables used for model and map credentials. Set them locally and keep secrets out of Git.

For a frontend-only walkthrough, use the repository's MSW mock mode with `VITE_USE_MOCK=true`.

## Project shape

```text
backend/   Spring Boot API, AI orchestration, integrations, WebSocket progress
frontend/  React web application and mock-first API layer
uniapp/    Vue 3 cross-platform / WeChat mini-program client
```

## Status

HelloJourney is under active development. Live integrations require credentials for the corresponding APIs.

## Live deployment

[HelloJourney](https://liufengwei.com/hellojourney/) runs under a subpath of the owner’s personal domain and requires authentication.

- [`AGENTS.md`](AGENTS.md) — Architecture, ports, deployment commands, constraints, and known issues for AI coding agents
- [`docs/INFRA.md`](docs/INFRA.md) — Infrastructure and troubleshooting
- [`docs/DEPLOY-JOURNEY.md`](docs/DEPLOY-JOURNEY.md) — Deployment guide from scratch
- [`deploy/verify-prod.sh`](deploy/verify-prod.sh) — Production checks with the configured SSH alias
  `ssh astrbot-server 'bash -s' < deploy/verify-prod.sh`
