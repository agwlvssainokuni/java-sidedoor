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

## 文書用の画面キャプチャ

```sh
npm run screenshots      # e2e/ で。docs/images/ と demo/images/ の画像を撮り直す(npm test では動かない)
```

画面を変えたら撮り直す。日時・ロケール・タイムゾーンを固定してあるので、画面が同じなら画像も変わらない。撮るものは `screenshots/docs.spec.ts`、設定は `playwright.screenshots.config.ts`。
