# java-sidedoor

[![CI](https://github.com/agwlvssainokuni/java-sidedoor/actions/workflows/ci.yml/badge.svg)](https://github.com/agwlvssainokuni/java-sidedoor/actions/workflows/ci.yml)

稼働中の Spring Boot アプリケーションの内部へ勝手口(side door)から入り、Bean のメソッドを直接呼んだり、メソッドの戻り値をスクリプトで差し替えたりする、開発・テスト支援ツールです。

> **本番環境には組み込まないでください。** 接続できる人は、だれでも任意のメソッドとスクリプトを実行できます。

| モジュール | 内容 |
| :--- | :--- |
| `core` | 対象アプリに組み込むライブラリ。HTTP API とスタブの部品を提供する |
| `webconsole` | ブラウザから操作する Web コンソール |
| `cli` | スクリプトファイルを一括で処理するコマンド。CI 向け |
| `demo` | 組込みの参照実装 |
| `integration` | Spring Security・Spring Data JPA・DevTools を使うアプリへの組込みを確かめるテスト |
| `e2e` | 結合テスト |

開発の状況は [PLAN.md](PLAN.md) を参照してください。

## 試す

Java 25 と Node.js(npm)が必要です。

```bash
./gradlew build

# 対象アプリの見本(8080)。別のターミナルで Web コンソール(9090)を起動する
(cd demo && java -jar build/libs/java-sidedoor-demo.jar)
java -jar webconsole/build/libs/java-sidedoor-webconsole.jar
```

ブラウザで <http://localhost:9090/> を開き、クラスに `cherry.sidedoor.demo.SampleService`、メソッドに `toBeInvoked1(long,long)` を選び、スクリプトに `[3, 4]` と書いて実行すると `7` が返ります。

CLI でも同じことができます。

```bash
alias sidedoor='java -jar cli/build/libs/java-sidedoor-cli.jar'

sidedoor invoke demo/invoke-samples          # メソッドを一括で呼び出す
sidedoor stub put demo/stub-samples          # スタブを登録する
curl 'http://localhost:8080/api/sample/stubbed1/int?p1=1030&p2=204'   # 1234 ではなく 9999
sidedoor stub remove demo/stub-samples       # 解除する
```

### スタブを当てる場所を変えてみる

`demo` には、複数のサービスを順に呼び出す注文のシナリオもあります([呼出しの階層](docs/architecture.md#62-注文のシナリオ))。<http://localhost:8080/> に注文、出荷、注文の取消し、商品の評価を送る画面があるので、Web コンソールと並べて開いてください。次の手順は、画面にも載せてあります。

同じ注文を2回送ると、2回目は失敗します。原因は在庫不足、二重決済、注文番号の重複の3つで、1つ解消すると次が現れます。

1. Web コンソールの「記録」のタブで、記録を始める。
2. 注文の画面で「注文する」を2回押す。成功と失敗が、比べる組として選ばれる。
3. Web コンソールで「比べる」を押し、候補の「基準と同じ結果のスタブを用意」から登録する。
4. 注文の画面でもう一度「注文する」を押し、次の原因で 3 に戻る。3つ解消すると成功する。

出荷も同じです。「出荷する」を2回押すと、2回目は失敗します。例外を投げるのは `ShipmentService.ship` ですが、候補には、原因になった末端の `OrderRepository.findByOrderNo` が出ます。注文の取消しは、`@Transactional` を使わず `TransactionTemplate` で更新する例です。「更新を取り消す場所」から用意するスタブの書き方が、注文や出荷と変わります。商品の評価は、失敗を例外ではなく結果の型で返す例です。

当てる場所を変えた例を `demo/shop-stubs` に用意してあります。入れ替えて、記録の違いを見比べてください。どの例でも、同じ注文を何度でも送れます。

```bash
sidedoor stub clear && sidedoor stub put demo/shop-stubs/leaf       # 末端に当てる。サービスのコードはすべて通る
sidedoor stub clear && sidedoor stub put demo/shop-stubs/service    # 途中のサービスに当てる。在庫も決済も動かさない
sidedoor stub clear && sidedoor stub put demo/shop-stubs/rollback   # 本物を動かして、データベースの更新だけを取り消す
```

`rollback` は、まだ送っていない注文番号で試してください。成功しても、注文は一覧に増えません(画面の結果にも、その旨が出ます)。決済とメールは取り消せないので、元の処理を動かさずに差し替えています。自分のアプリで更新を取り消すときも、外部への作用は別に差し替えてください。

データは、注文の画面の「初期の状態に戻す」か、demo の再起動で元に戻ります。スタブと記録は、画面からは消えません(Web コンソールの「全解除」「全消去」で消します)。

## ライセンスヘッダ

Java、`*.gradle.kts`、フロントエンドと e2e の TypeScript・CSS の先頭には Apache License 2.0 のヘッダが必要です。`./gradlew build` の `spotlessCheck` が検査します(コードの整形は検査しません)。
ヘッダのないファイルは `./gradlew spotlessApply` で付けられます。ヘッダの文面はルートの `build.gradle.kts` に1か所だけあります。

## 自分のアプリに組み込む

Spring Boot 4.2 系、Java 25 以上に対応します。公開リポジトリには置いていないので、手元の Maven リポジトリへ入れて使います。

Spring Boot 4.1 系のアプリにも組み込めます(4.1.4 で確認)。ただし、Gradle の `platform(...)` で Spring Boot の版をそろえているアプリでは、`core` に合わせて 4.2 系に上がります。4.1 系のままにするには、`enforcedPlatform(...)` を使ってください。`io.spring.dependency-management` プラグインや Maven の `spring-boot-starter-parent` を使うアプリでは、版は変わりません。

```bash
./gradlew :core:publishToMavenLocal
```

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}
dependencies {
    implementation("cherry.sidedoor:java-sidedoor-core:0.1.0-SNAPSHOT")
}
```

これだけでメソッドを呼び出せます。スタブを使うには `spring-boot-starter-aspectj` を加え、差し替えを許す範囲を示すアスペクトを1つ用意します。

```java
@Aspect
@Component
public class StubAspect {

    private final StubInterception stubs;

    public StubAspect(StubInterception stubs) {
        this.stubs = stubs;
    }

    @Around("execution(* com.example.service..*(..))")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        return stubs.around(pjp);
    }
}
```

パッケージが機能ごとに分かれているアプリでは、アノテーションで範囲を示せます。業務の処理が `@Component` のクラスにもあるなら、それも加えると、スタブを当てる場所が細かく分かります。

```java
@Around("within(com.example..*) && !within(jakarta.servlet.Filter+)"
        + " && (@within(org.springframework.stereotype.Service)"
        + " || @within(org.springframework.stereotype.Component)"
        + " || @within(org.springframework.stereotype.Repository))"
        + " || execution(* com.example..*Repository.*(..))")   // Spring Data のリポジトリ
```

> `@Component` を範囲に入れるときは、`!within(jakarta.servlet.Filter+)` でサーブレットフィルターを必ず除いてください。フィルターがプロキシになると、アプリが起動しなくなることがあります。

対象アプリが Spring Security を使っている場合は、`/sidedoor/**` を許可し、CSRF 保護の対象から外します。

> **必ず先に[共有キー](#アクセス制御)(`sidedoor.api.key`)を設定してください。** この設定を加えると、Spring Security は `/sidedoor/**` を保護しなくなります。共有キーは自動では付かず、設定しなければ、接続できる人はだれでも任意のコードを実行できます。

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http) {
    return http
            .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers("/sidedoor/**").permitAll()              // 加える
                    .anyRequest().authenticated())
            .csrf(csrf -> csrf.ignoringRequestMatchers("/sidedoor/**"))       // 加える
            .httpBasic(withDefaults())
            .build();
}
```

- Spring Data のリポジトリは、インタフェースの名前を指定して呼び出せます。スタブの範囲には `execution(* com.example.repository..*(..))` のように加えます(`within` は当たりません)。
- スタブが効くのは、アスペクトの範囲にあるメソッドだけです。範囲の外のメソッドにも登録はできますが、動きません。Web コンソールのスタブ一覧で、呼んだはずのスタブが「まだ動いていません」のままなら、範囲を確かめてください。
- 呼出しを記録して2つのリクエストを比べるときは、サービスだけでなく、末端(リポジトリ、Mapper、DAO)もアスペクトの範囲に入れてください。結果が最初に食い違った場所が、より細かく分かります。1回目と同じ結果になるスタブのスクリプトも、記録から作れます([仕組みと限界](docs/architecture.md#38-呼出しの記録と比較))。記録には引数と戻り値が残ります。パスワードなどは既定で隠しますが、名前などで見分けるので、すべてを隠せるとは限りません。本物の個人情報や秘密の値を扱う環境では使わないでください。
- 遅延読込みの関連を持つ JPA のエンティティは、そのままでは結果に表示できません。依存に `tools.jackson.datatype:jackson-datatype-hibernate7` を加えると、読み込んでいない関連を null として表示します(代わりに、JPA の `@Transient` の項目は表示されなくなります)。
- DevTools で再起動すると、登録したスタブは消えます。`StubFileLoader` で起動時に一括登録すれば、再起動のたびに登録されます。
- リバースプロキシを経由するときは、`Host` ヘッダを書き換えないでください。別オリジンからの要求とみなされ、拒否されることがあります。
- 起動時に GraalVM の警告が出ます。抑えるには `--enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow -Dpolyglot.engine.WarnInterpreterOnly=false` を付けて起動します。

`SecurityFilterChain` が複数あるときの書き方、認可やトランザクションとスタブの順などの詳細は、[構成と振る舞い](docs/architecture.md#37-spring-securityspring-data-jpadevtools-との組合せ)にあります。

## スクリプト

JavaScript で書き、最後の式の値が引数または戻り値になります。値は宣言の型へ変換されます。

```javascript
[3, 4]                                              // 引数2つ
[{val1: 1, val2: 2}, "2026-01-02"]                  // record や日付へも変換される
Java.type("java.time.LocalDate").now()              // Java の型を直接使う
arg0 > 100 ? 9999 : arg0 + arg1                     // スタブ: 元の引数で分ける
arg0 > 100 ? 9999 : proceed()                       // スタブ: 元の処理を呼ぶ
throw new (Java.type("java.lang.IllegalStateException"))("異常系")   // スタブ: 例外を起こす
make("a.b.Result$Done", {value: 1})                 // クラスを指定して作る(宣言の型がインタフェースのときなど)
```

`proceed()` で元の処理を最後まで動かし、データベースの更新だけを取り消すこともできます。更新のリクエストを、データを戻さずに何度でも実行できます([書き方と限界](docs/architecture.md#更新を取り消して同じリクエストを何度でも実行する))。

ファイルにするときは `<クラス名>/<メソッド>.js` に置きます。オーバーロードは引数型で区別します。

```text
stub-samples/
└── cherry.sidedoor.demo.SampleService/
    ├── toBeStubbed1(Integer,Integer).js
    └── toBeStubbed2.js
```

## アクセス制御

秘密情報はコードに書かず、環境変数などで渡してください。

| 設定 | 対象 | 内容 |
| :--- | :--- | :--- |
| `SIDEDOOR_API_KEY`(`sidedoor.api.key`) | 対象アプリ・webconsole・cli | 共有キー。3つに同じ値を設定する |
| `SIDEDOOR_API_ENABLED=false`(`sidedoor.api.enabled`) | 対象アプリ | HTTP API を開かない |
| `SIDEDOOR_RECORDING_MASK`(`sidedoor.recording.mask`) | 対象アプリ | 呼出しの記録で値を隠す、引数や項目の名前。既定は `password,passwd,pwd,passphrase,secret`。[見分け方](docs/architecture.md#秘密の値) |
| `sidedoor.console.users[0].username` / `.password` | webconsole | Basic 認証の利用者。パスワードは `{bcrypt}` のハッシュでもよい |
| `sidedoor.console.backend-url` | webconsole | 対象アプリの URL |

共有キーを設定しない場合、対象アプリに接続できる人はだれでも操作できます。信頼できるネットワークだけで使ってください。

Web コンソールと `demo` は、既定では起動したマシンからだけ接続できます(`127.0.0.1` で待ち受けます)。ほかのマシンから使うときは、`--server.address=0.0.0.0` か環境変数 `SERVER_ADDRESS=0.0.0.0` を付けて起動し、共有キーと Basic 認証の利用者を必ず設定してください。自分のアプリの待受けは、そのアプリの設定のままです。

## 文書

- [要件](docs/requirements.md)
- [設計上の決定](docs/decisions.md)
- [構成と振る舞い](docs/architecture.md)(設定項目、CLI、Web コンソールの詳細)
- [HTTP API](docs/api.md)

## ライセンス

[Apache License 2.0](LICENSE)
