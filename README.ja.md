# HelloJourney

[English](README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · **日本語** · [한국어](README.ko.md)

> 目的地、予算、旅の好みを入力すると、HelloJourney が日ごとの旅程を作成します。作成後も自由に調整できます。

[リポジトリ](https://github.com/kdjfs/HelloJourney) · [GPL-2.0 ライセンス](LICENSE)

HelloJourney は地図や天気、旅行ガイドの情報を AI の提案に取り入れます。React の Web アプリと UniApp 製の WeChat ミニプログラムから、作成の進捗や観光スポットの詳細を確認できます。バックエンドには Spring Boot を使用しています。

## 主な機能

- **旅程の作成**には複数の大規模言語モデルのサービスを利用でき、会話の流れに沿って追加の質問もできます。
- **旅程の検証**では、モデルのツール呼び出し機能で情報を取得し、構造化された JSON を生成します。レビューエージェントが要件を満たさない旅程を除外します。
- **地図と天気**は Tencent Maps、AMap、Google Maps と連携し、天気の確認、施設（POI）の検索、ジオコーディング、経路探索に対応します。障害時は自動で接続先を切り替えます。
- **観光スポットの写真**は AMap の POI と照合し、一致を確認できない場合は既定のカードを表示します。
- **旅程の編集**では、訪問日の変更や操作の取り消し、やり直しができます。AI による部分的な変更案は、内容を確認してから採用または却下できます。
- **ナレッジグラフ**では ECharts を使って目的地同士のつながりを表示します。
- **対話型地図**では AMap のダークテーマの 3D 地図に番号付きマーカーと情報ウィンドウを表示します。経路を取得できない場合は代替表示に切り替わります。
- **言語と便利な機能**として、中国語・英語・日本語の表示、旅程の PNG 出力、予約リマインダーに対応しています。読み取り専用の設定画面に秘密情報は表示されません。
- **非同期処理**の進捗は WebSocket で通知されます。失敗した部分だけの再実行や履歴の確認もできます。
- **対応クライアント**は React の Web アプリ、UniApp のクロスプラットフォームアプリ、WeChat ミニプログラムです。
- **開発とテスト**には MSW のモック API を使い、バックエンドは JUnit 5 と Mockito でテストします。

## 技術スタック

| レイヤー | 使用技術 |
| --- | --- |
| フロントエンド | React 19 · TypeScript · Vite · Ant Design · ECharts · i18next |
| バックエンド | Java 17 · Spring Boot 3 · WebSocket · OkHttp |
| モバイル | UniApp · Vue 3 · TypeScript |
| AI・データ | DeepSeek · OpenAI 互換サービス · Tencent Maps · AMap · Google Maps |
| テスト・品質管理 | MSW · JUnit 5 · Mockito · Vitest · ESLint |

## クイックスタート

**必要な環境** JDK 17+ · Maven 3.8+ · Node.js 20+ · npm 10+

```bash
git clone https://github.com/kdjfs/HelloJourney.git
cd HelloJourney
```

**バックエンドの起動**

```bash
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

**別のターミナルでプロジェクトのルートからフロントエンドを起動**

```bash
cd frontend
npm ci
npm run dev
```

フロントエンドは `http://localhost:5173`、バックエンドは既定で `http://localhost:8000` で起動します。[`application.yml`](backend/src/main/resources/application.yml) を参照し、モデルと地図サービスの API キーをローカルの環境変数に設定してください。秘密情報は Git にコミットしないでください。

フロントエンドだけを試す場合は、起動前に `VITE_USE_MOCK=true` を設定すると MSW のモックデータを利用できます。

## ディレクトリ構成

```text
backend/   Spring Boot API、AI の処理制御、外部サービス連携、WebSocket による進捗通知
frontend/  React の Web アプリとモック対応の API 層
uniapp/    Vue 3 ベースのクロスプラットフォームアプリと WeChat ミニプログラム
```

## 開発状況

現在も開発を続けています。外部サービスに実際に接続するには、各サービスの API 認証情報が必要です。

## 本番環境

[HelloJourney](https://liufengwei.com/hellojourney/) は個人ドメインのサブパスに配置されています。アクセスには認証が必要です。

- [`AGENTS.md`](AGENTS.md) — AI コーディング支援ツール向けの構成、ポート、デプロイ手順、制約、既知の問題
- [`docs/INFRA.md`](docs/INFRA.md) — インフラ構成とトラブルシューティング一覧
- [`docs/DEPLOY-JOURNEY.md`](docs/DEPLOY-JOURNEY.md) — 初めてのデプロイ手順
- [`deploy/verify-prod.sh`](deploy/verify-prod.sh) — SSH エイリアスを設定した環境から本番環境を確認するスクリプト
  `ssh astrbot-server 'bash -s' < deploy/verify-prod.sh`
