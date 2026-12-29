# java-sidedoor

[![CI](https://github.com/agwlvssainokuni/java-sidedoor/actions/workflows/ci.yml/badge.svg)](https://github.com/agwlvssainokuni/java-sidedoor/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/agwlvssainokuni/java-sidedoor)](https://github.com/agwlvssainokuni/java-sidedoor/releases/latest)
[![License](https://img.shields.io/github/license/agwlvssainokuni/java-sidedoor)](LICENSE)
[![Java 25+](https://img.shields.io/badge/Java-25%2B-blue)](#自分のアプリで使う)

稼働中の Spring Boot アプリケーションの内部へ勝手口(side door)から入り、Bean のメソッドを直接呼んだり、メソッドの戻り値をスクリプトで差し替えたりする、開発・テスト支援ツールです。

> **本番環境には組み込まないでください。** 接続できる人は、だれでも任意のメソッドとスクリプトを実行できます。

- **メソッドを直接呼ぶ**: 画面や HTTP を通さずに、サービスやリポジトリのメソッドを呼び、結果を見る。
- **戻り値を差し替える**: 動かしたまま、メソッドの戻り値や例外を JavaScript で差し替える(スタブ)。
- **2つのリクエストを比べる**: 「1回目は成功し、2回目は失敗する」リクエストの呼出しを記録して比べ、原因のメソッドを探す。同じリクエストを何度でも成功させるスタブも、記録から作れる。

![Web コンソールの比較の結果。成功したリクエストと失敗したリクエストで、戻り値の食い違ったメソッドが出ている](docs/images/console-comparison.png)

## 試す

Java 25 と Node.js(npm)が必要です。

```bash
./gradlew build

# 対象アプリの見本(8080)。別のターミナルで Web コンソール(9090)を起動する
(cd demo && java -jar build/libs/java-sidedoor-demo.jar)
java -jar webconsole/build/libs/java-sidedoor-webconsole.jar
```

ブラウザで <http://localhost:9090/> を開き、クラスに `cherry.sidedoor.demo.SampleService`、メソッドに `toBeInvoked1(long,long)` を選び、スクリプトに `[3, 4]` と書いて実行すると `7` が返ります。

続きは **[demo で試す](demo/README.md)** にあります。「こう操作すると、こうなる」という形で、機能を1つずつ試せます。

## 自分のアプリで使う

Java 25 以上、Spring Boot 4.2 系に対応します。次の3つで組み込めます。

1. 依存に `cherry.sidedoor:java-sidedoor-core` と `spring-boot-starter-aspectj` を加える。core は、Releases の zip を手元の Maven リポジトリに展開して使う。
2. 差し替えと記録を許す範囲を示すアスペクトを1つ置く。
3. 対象アプリ、Web コンソール、CLI に、同じ共有キー(`SIDEDOOR_API_KEY`)を設定する。

core の zip と、Web コンソールと CLI の jar は、[Releases](https://github.com/agwlvssainokuni/java-sidedoor/releases) にあります。版ごとの違いは、[変更点](CHANGELOG.md)を見てください。

手順、本番用の jar に入れない方法、Spring Security の設定、Web コンソールと CLI の使い方、困ったときの対処は、**[ユーザガイド](docs/guide.md)** にあります。

> 共有キーを設定しなければ、対象アプリに接続できる人はだれでも、任意のコードを実行できます。信頼できるネットワークだけで使ってください。

## 文書

| 文書 | 内容 |
| :--- | :--- |
| [demo で試す](demo/README.md) | 機能を1つずつ試す手順 |
| [ユーザガイド](docs/guide.md) | 組込み、Web コンソール、CLI、スクリプト、困ったとき |
| [HTTP API](docs/api.md) | 自分のツールから使うとき |
| [構成と振る舞い](docs/architecture.md) | しくみ、変換の規則、限界の詳細 |
| [要件](docs/requirements.md)、[設計上の決定](docs/decisions.md) | 何を、なぜそう作ったか |

## 開発する

| モジュール | 内容 |
| :--- | :--- |
| `core` | 対象アプリに組み込むライブラリ。HTTP API とスタブの部品を提供する |
| `webconsole` | ブラウザから操作する Web コンソール |
| `cli` | スクリプトファイルの一括処理と、リクエストの記録・比較を行うコマンド。CI 向け |
| `demo` | 組込みの参照実装 |
| `integration` | Spring Security・Spring Data JPA・DevTools を使うアプリへの組込みを確かめるテスト |
| `e2e` | 結合テストと、文書用の画面キャプチャ([使い方](e2e/README.md)) |

開発の状況は [PLAN.md](PLAN.md) を参照してください。

Java、`*.gradle.kts`、フロントエンドと e2e の TypeScript・CSS の先頭には Apache License 2.0 のヘッダが必要です。`./gradlew build` の `spotlessCheck` が検査します(コードの整形は検査しません)。
ヘッダのないファイルは `./gradlew spotlessApply` で付けられます。ヘッダの文面はルートの `build.gradle.kts` に1か所だけあります。

### リリースする

タグを打つと、GitHub Actions が core の zip と、Web コンソールと CLI の jar を作り、結合テスト(e2e)を行ってから、[Releases](https://github.com/agwlvssainokuni/java-sidedoor/releases) に出します。どこかで失敗すれば、何も出しません。

1. 版を決める。使う側に影響する変更があれば2つ目の数字を、なければ3つ目の数字を上げる。
2. 次の3つを直した pull request を出す。そろっているかは CI が確かめる(手元では `.github/release-notes.sh`)。
   - `gradle.properties` の `version`(`-SNAPSHOT` を外す)
   - `CHANGELOG.md` の「次の版」の見出しを、その版と日付にする
   - `docs/guide.md` の 1.1 と 1.2 にある版
3. マージして、`main` の CI が成功したら、そのコミットにタグを打つ。

   ```bash
   V=v$(sed -n 's/^version=//p' gradle.properties)
   git tag "$V" && git push origin "$V"
   ```

4. `gradle.properties` の `version` を、次の版の `-SNAPSHOT` にする。

この仕組みを変えたときは、`gh workflow run release.yml --ref <ブランチ>` で、公開の手前までを試せます。

## ライセンス

[Apache License 2.0](LICENSE)
