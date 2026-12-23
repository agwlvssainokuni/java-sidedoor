# 作業計画と進捗

`[x]` は完了(テストで確認済み)、`[ ]` は未完了。

設計: [要件](docs/requirements.md) / [設計上の決定](docs/decisions.md) / [構成と振る舞い](docs/architecture.md) / [HTTP API](docs/api.md)

## 1. 設計と土台

- [x] 要件・設計上の決定・構成・API の文書化
- [x] Gradle マルチプロジェクトの土台(wrapper、バージョンカタログ、各モジュール)

## 2. core(組込みライブラリ)

- [x] スクリプト評価と値の変換
- [x] クラス・メソッド・Bean の解決
- [x] メソッド呼出し
- [x] スタブの保持・横取り・実行
- [x] スクリプトファイルからの一括登録
- [x] HTTP API とエラー応答
- [x] 共有キーの検証・監査ログ・自動構成

## 3. demo(参照実装)

- [x] サンプルの Service・Controller・アスペクト
- [x] 起動時のスタブ一括登録とサンプルスクリプト

## 4. cli

- [x] 共通オプション・HTTP クライアント
- [x] `invoke`・`stub` の各コマンド
- [x] テキスト・JSON の出力と終了コード

## 5. webconsole

- [x] サーバ: 画面の配信・中継・エラー応答
- [x] サーバ: Basic 認証・セキュリティヘッダ
- [x] 画面: 対象の選択と入力支援
- [x] 画面: 呼出しと結果の表示
- [x] 画面: スタブの登録・一覧・解除
- [x] 画面: 履歴とスクリプトの保存
- [x] 画面を jar に同梱するビルド

## 6. 結合と仕上げ

- [x] e2e テスト(共有キーなし・あり)
- [x] 全体のコードレビューと指摘の反映
  - [x] core・demo
  - [x] cli・webconsole
- [x] README(導入・使い方・注意事項)
- [x] ソースファイルのライセンスヘッダ(Java・TypeScript・CSS)

## 7. 初期実装の後の改善

- [x] JSpecify の `@NullMarked` を全モジュールへ広げ、NullAway で検査する
- [x] ライセンスヘッダを Spotless で検査する(ビルドファイルにもヘッダを付ける)
- [x] CI(GitHub Actions)で、3つの OS でのビルドと e2e を自動で実行する
- [x] 実際の構成のアプリへの組込みを、テスト専用のモジュール `integration` で確かめる
  - [x] Spring Security(既定の保護、CSRF、メソッドの認可)
  - [x] Spring Data JPA(リポジトリの呼出しとスタブ、エンティティ、トランザクション)
  - [x] DevTools(再起動用のクラスローダー、再起動の前後)
  - [x] オブジェクトの項目に入れた Java のオブジェクトを、JSON を経由せずに渡す(確認で見つかった不具合)
- [x] 総称型の引数を持つメソッドを、実際の型でも指定できるようにする(`findById(Object)` を `findById(Long)` でも)
- [x] メソッドの候補に、総称型の引数の実際の型を添えて表示する(`/methods` の `actualMethod`、Web コンソールの選択肢)
- [x] API の未定義のパスと許可しない HTTP メソッドに、エラーコードの付いた 404・405 を返す(Spring Security を使うアプリでも 401 に変わらないようにする)
- [x] テストの要求が、同じポートを使う別のサーバに届いてまれに失敗する問題を直す(テストのアプリを `127.0.0.1` だけで待ち受けさせる)
- [ ] `Optional` の引数と戻り値で、`null` を空の `Optional` とみなす
- [ ] Web コンソールの保存の案内に、実際に保存するファイル名を示す

## 検証の記録

2026-12-24、`./gradlew clean build` と e2e を実行し、すべて成功した。

| 対象 | 件数 |
| :--- | ---: |
| core(JUnit) | 463 |
| demo(JUnit) | 28 |
| cli(JUnit) | 39 |
| webconsole サーバ(JUnit) | 38 |
| webconsole 画面(Vitest) | 62 |
| integration(JUnit) | 62 |
| e2e(Playwright、共有キーなし・あり) | 53 |
