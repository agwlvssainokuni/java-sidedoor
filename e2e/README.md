# e2e

Playwright(Chromium)による結合テスト。java の実プロセスで demo・webconsole・cli を起動して検証する。

```sh
./gradlew build          # リポジトリのルートで。各 jar を作る
cd e2e
npm ci
npx playwright install chromium
npm test                 # 全シナリオ。個別は npx playwright test tests/cli.spec.ts
```

- jar は実行前に一時ディレクトリへコピーして使い、ポートは空きポートを選ぶ(8080・9090 には依存しない)。
- 構成(共有キーの有無、利用者、起動時ロードなど)ごとに必要なプロセスだけを起動し、終了時に止める。起動に失敗したときはプロセスのログを表示する。
