# HelloJourney

[English](README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [日本語](README.ja.md) · **한국어**

> 목적지와 예산, 여행 취향을 입력하면 HelloJourney가 일정을 짜 줍니다. 완성된 일정은 언제든 수정할 수 있습니다.

[저장소](https://github.com/kdjfs/HelloJourney) · [GPL-2.0 라이선스](LICENSE)

HelloJourney는 AI가 제안한 일정에 지도, 날씨, 여행 가이드 정보를 반영합니다. React 웹 앱과 UniApp 기반 WeChat 미니 프로그램에서 일정 생성 진행 상황과 관광지 정보를 확인할 수 있습니다. 백엔드는 Spring Boot로 구현했습니다.

## 주요 기능

- **여행 일정 생성**에는 여러 대규모 언어 모델 서비스를 사용할 수 있으며, 이전 대화에 이어 추가 질문을 할 수 있습니다.
- **일정 검토** 과정에서는 모델의 도구 호출 기능으로 정보를 수집하고 구조화된 JSON을 생성합니다. 검토 에이전트가 조건에 맞지 않는 일정을 걸러 냅니다.
- **지도 및 날씨** 기능은 Tencent Maps, AMap, Google Maps와 연동하며 날씨 조회, 관심 지점(POI) 검색, 지오코딩, 경로 탐색을 지원합니다. 장애가 발생하면 다른 서비스로 자동 전환합니다.
- **관광지 사진**은 AMap의 POI와 대조하며, 일치 여부를 확인할 수 없으면 기본 카드를 표시합니다.
- **일정 편집** 화면에서 방문 날짜를 옮기거나 작업을 취소하고 다시 실행할 수 있습니다. AI가 제안한 부분 변경 사항을 검토한 뒤 적용하거나 거절할 수 있습니다.
- **지식 그래프**는 ECharts로 여행지 간의 관계를 보여 줍니다.
- **대화형 지도**는 AMap의 어두운 테마 3D 지도에 번호가 있는 마커와 정보 창을 표시합니다. 경로를 불러오지 못하면 대체 표시 방식으로 전환합니다.
- **언어 및 편의 기능**으로 중국어, 영어, 일본어 인터페이스와 일정 PNG 내보내기, 예약 알림을 지원합니다. 읽기 전용 설정 화면에는 비밀 키가 표시되지 않습니다.
- **비동기 생성** 중에는 WebSocket으로 진행 상황을 알립니다. 실패한 부분만 다시 시도하거나 이전 기록을 확인할 수 있습니다.
- **지원 플랫폼**은 React 웹 앱, UniApp 크로스 플랫폼 앱, WeChat 미니 프로그램입니다.
- **개발 및 테스트**에는 MSW 모의 API를 사용하며 백엔드는 JUnit 5와 Mockito로 테스트합니다.

## 기술 스택

| 계층 | 사용 기술 |
| --- | --- |
| 웹 | React 19 · TypeScript · Vite · Ant Design · ECharts · i18next |
| 백엔드 | Java 17 · Spring Boot 3 · WebSocket · OkHttp |
| 모바일 | UniApp · Vue 3 · TypeScript |
| AI 및 데이터 | DeepSeek · OpenAI 호환 서비스 · Tencent Maps · AMap · Google Maps |
| 테스트 및 품질 관리 | MSW · JUnit 5 · Mockito · Vitest · ESLint |

## 빠른 시작

**필수 환경** JDK 17+ · Maven 3.8+ · Node.js 20+ · npm 10+

```bash
git clone https://github.com/kdjfs/HelloJourney.git
cd HelloJourney
```

**백엔드 실행**

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

**새 터미널에서 프로젝트 루트로 이동한 후 프런트엔드 실행**

```bash
cd frontend
npm ci
npm run dev
```

프런트엔드 주소는 `http://localhost:5173`이며 백엔드 기본 주소는 `http://localhost:8000`입니다. [`application.yml`](backend/src/main/resources/application.yml) 파일을 참고해 모델 및 지도 서비스의 API 키를 로컬 환경 변수로 설정하세요. 비밀 키는 Git에 커밋하지 마세요.

프런트엔드만 사용해 보려면 실행 전에 `VITE_USE_MOCK=true`로 설정해 MSW 모의 데이터를 사용하세요.

## 프로젝트 구조

```text
backend/   Spring Boot API, AI 작업 조율, 외부 서비스 연동, WebSocket 진행 상황 알림
frontend/  React 웹 앱과 모의 데이터를 지원하는 API 계층
uniapp/    Vue 3 기반 크로스 플랫폼 앱과 WeChat 미니 프로그램
```

## 개발 현황

현재 개발이 진행 중입니다. 실제 외부 서비스에 연결하려면 각 서비스의 API 인증 정보가 필요합니다.

## 운영 환경

[HelloJourney](https://liufengwei.com/hellojourney/) 앱은 개인 도메인의 하위 경로에 배포되어 있으며 접속하려면 인증이 필요합니다.

- [`AGENTS.md`](AGENTS.md) — AI 코딩 도구를 위한 시스템 구성, 포트, 배포 명령, 제약 사항 및 알려진 문제
- [`docs/INFRA.md`](docs/INFRA.md) — 인프라 구성 및 문제 해결 표
- [`docs/DEPLOY-JOURNEY.md`](docs/DEPLOY-JOURNEY.md) — 처음부터 배포하는 방법
- [`deploy/verify-prod.sh`](deploy/verify-prod.sh) — SSH 별칭을 설정한 환경에서 운영 서버를 점검하는 스크립트
  `ssh astrbot-server 'bash -s' < deploy/verify-prod.sh`
