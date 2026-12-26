# 構成と振る舞い

しくみと、細かな規則の説明。使い方は[ユーザガイド](guide.md)にある。

## 1. 全体構成

```mermaid
flowchart LR
    Browser["ブラウザ"] -->|HTTP| Console["webconsole<br/>画面の配信・中継・認証"]
    Console -->|"/sidedoor/** + 共有キー"| API
    CLI["cli"] -->|"/sidedoor/** + 共有キー"| API
    subgraph App["対象アプリ(例: demo)"]
        API["HTTP API"] --> Core["core<br/>呼出し・スタブ・記録"]
        Filter["記録のフィルタ(全リクエスト)"] --> Core
        Aspect["アスペクト(対象アプリが用意)"] --> Core
        Aspect -.->|横取り| Bean["業務 Bean"]
    end
```

| モジュール | パッケージ | 成果物 | 既定ポート |
| :--- | :--- | :--- | :---: |
| `core` | `cherry.sidedoor` | `java-sidedoor-core.jar`(対象アプリに組み込むライブラリ) | — |
| `demo` | `cherry.sidedoor.demo` | `java-sidedoor-demo.jar`(参照実装) | 8080 |
| `cli` | `cherry.sidedoor.cli` | `java-sidedoor-cli.jar` | — |
| `webconsole` | `cherry.sidedoor.console` | `java-sidedoor-webconsole.jar`(画面は `webconsole/frontend`) | 9090 |
| `integration` | `cherry.sidedoor.integration` | なし(Spring Security・Spring Data JPA・DevTools を使うアプリへの組込みを確かめるテスト) | — |
| `e2e` | — | Playwright による結合テスト | — |

`cli` と `webconsole` は `core` に依存せず、[HTTP API](api.md) だけで結合する。

## 2. 設定項目

| 項目 | 環境変数 | 既定 | 読むモジュール | 内容 |
| :--- | :--- | :--- | :--- | :--- |
| `sidedoor.api.enabled` | `SIDEDOOR_API_ENABLED` | `true` | core | HTTP API の有効・無効 |
| `sidedoor.api.key` | `SIDEDOOR_API_KEY` | (なし) | core・webconsole・cli | 共有キー。空文字・空白のみは設定エラー |
| `sidedoor.api.header` | `SIDEDOOR_API_HEADER` | `X-Sidedoor-Api-Key` | core・webconsole・cli | 共有キーのヘッダ名 |
| `sidedoor.recording.mask` | `SIDEDOOR_RECORDING_MASK` | `password,passwd,pwd,passphrase,secret` | core | 呼出しの記録で値を隠す、引数や項目の名前([秘密の値](#秘密の値))。空にすると何も隠さない |
| `sidedoor.console.backend-url` | `SIDEDOOR_CONSOLE_BACKENDURL` | `http://localhost:8080` | webconsole | 対象アプリの URL(コンテキストパスを含めてよい) |
| `sidedoor.console.connect-timeout` | | `5s` | webconsole | 接続の時間切れ |
| `sidedoor.console.read-timeout` | | `5m` | webconsole | 応答待ちの時間切れ |
| `sidedoor.console.users[].username` / `.password` | | (なし) | webconsole | Basic 認証の利用者 |
| — | `SIDEDOOR_URL` | `http://localhost:8080` | cli | 接続先(`--url` が優先) |
| `server.address` | `SERVER_ADDRESS` | `127.0.0.1` | webconsole・demo | 待ち受けるアドレス。ほかのマシンから使うときに `0.0.0.0` などにする |

cli は Spring を使わないため、環境変数だけを読む。cli では、共有キーの空文字は未設定として扱い、空白のみを引数エラーとする(CI で未定義の変数が空文字になるため。キーが必要な対象アプリは 401 を返すので、無防備にはならない)。

## 3. core

パッケージ(`cherry.sidedoor` の下)は、役割ごとに次のように分ける。依存は表の右の列だけとし、循環させない。

| パッケージ | 役割 | 依存 |
| :--- | :--- | :--- |
| `value` | 値を、後で変わらない形に残す(要約、写し、秘密の値の隠し方、2つの写しの比べ方) | なし |
| `resolve` | 名前からクラス、メソッド、Bean を決める | なし |
| `script` | スクリプトの評価と、型の変換 | `value` |
| `invoke` | メソッドの呼出し | `resolve`、`script` |
| `record` | リクエストごとの呼出しの記録と、2つの記録の比較 | `value` |
| `stub` | スタブの登録と、呼出しの横取り。対象アプリが使う `StubInterception` と `StubFileLoader` もここにある | `record`、`resolve`、`script` |
| `generate` | 記録した呼出しからの、スタブのスクリプト作り | `record`、`resolve`、`script`、`value` |
| `web` | HTTP API と、リクエストの記録のためのフィルタ | `autoconfigure` のほかのすべて(`script` を除く) |
| `autoconfigure` | Spring Boot の自動構成 | すべて |

### 3.1 組込み

- Spring Boot の自動構成で部品を登録する。Web、AspectJ、トランザクションの部品(`spring-tx`)は必須の依存にしない(ないクラスパスでも起動できる)。
- HTTP API は、Servlet の Web アプリで `sidedoor.api.enabled` が未設定か `true` のときだけ登録する(それ以外の値は無効とみなす)。専用のサーブレットを `/sidedoor/*` に登録するため、Spring MVC がなくても使える。
- 共有キーの検証は `/sidedoor/*` に限定した Servlet フィルタで行う。UTF-8 のバイト列を定数時間で比較する。不一致は 401 `UNAUTHORIZED`。
- 共有キーが空文字・空白のみなら起動に失敗させる。未設定なら、保護されていないことを起動時に WARN で出す。
- ブラウザが別オリジンのページから送った要求(`Sec-Fetch-Site` が `same-origin`・`none` 以外、または `Sec-Fetch-Site` がなく `Origin` が要求先と異なるもの)は、対象アプリの CORS 設定にかかわらず 403 `CROSS_ORIGIN` で拒否する。
- 呼出しを記録するフィルタ(§3.8)だけは、API を登録するときに、対象アプリのすべてのパスに登録する。記録していなければ、何もせずに通す。
- 対象アプリの Spring MVC の設定(パスの接頭辞、CORS、API バージョニング、`@ModelAttribute` など)の影響を受けない。その代わり、`spring.jpa.open-in-view` のような `DispatcherServlet` に依存する機能も効かない。遅延読込みの関連を持つエンティティを返すと `serializationError` になる(§3.7)。
- 対象アプリ内の転送(forward)ではフィルタを通らないため、API の中でも共有キーを検証する。
- API の処理で起きた例外は API の中で処理し、対象アプリの例外処理(`@ControllerAdvice` など)に渡さない。
- 呼出し、スタブの登録・解除、記録の開始・停止・消去を、ロガー `cherry.sidedoor.audit` に INFO で記録する(操作、クラス、メソッド、結果、接続元アドレス。スクリプトの本文は DEBUG)。

### 3.2 スクリプト

- GraalVM JavaScript を Polyglot API で評価する。評価ごとに新しいコンテキストを使い、状態を持ち越さない。`Engine` は共有する。
- すべてのアクセスを許可し、`Java.type(...)` は対象アプリのクラスローダーで解決する。
- 変数: `appctx`(`ApplicationContext`)、`args`(引数の配列。呼出しでは空)、`arg0`、`arg1`、…。スタブでは、元の処理を呼ぶ関数 `proceed` も使える(§3.5)。
- `make("a.b.Outcome$Done", {value: 1})` は、クラスを指定してオブジェクトを作る関数である。普通は、オブジェクトリテラルが宣言の型へ変換されるので(§3.3)、要らない。宣言の型がインタフェースのとき(sealed の結果型など)や、コンストラクタと setter からは作れないクラスのときに使う。
  - 項目(フィールド)へ直に値を入れるので、項目の名前で書く。親のクラスの項目も書ける。値は、項目の型へ §3.3 の規則で変換する。書かない項目は、クラスの作りどおりの初めの値になる。
  - 引数のないコンストラクタがあれば使い、なければ、コンストラクタを動かさずに作る。レコードは標準のコンストラクタで作る。
  - インタフェース、抽象クラス、列挙型は作れない。クラスや項目の名前の誤りは、スクリプトのエラーになる。
- スクリプトの最後の式の値が結果になる。評価結果は次の規則で Java の値にする(入れ子にも適用する)。

| JavaScript の値 | Java の値 |
| :--- | :--- |
| Java のオブジェクト | そのまま |
| `null`、`undefined` | null(最上位の `undefined` は「値なし」として区別する) |
| 真偽値、文字列 | `Boolean`、`String` |
| 数値、BigInt | 収まる順に `Integer`、`Long`、`BigInteger`、`Double` |
| `Date` | `Instant` |
| 配列、`Set` | `List` |
| `Map`、その他のオブジェクト | `Map`(キーの順を保つ) |

循環参照のある値、関数、`Error`、`Promise`、イテレータ、不正な `Date` など、対応する Java の値がないものはスクリプトエラーとする。Java のコレクションに入れた JavaScript の値は変換しない(JavaScript の配列・オブジェクトを使うか、Java の値を入れること)。Java の型のメンバーは、public なクラスのものだけを使える(GraalVM の制約)。

### 3.3 型の変換

引数とスタブの戻り値に共通の規則。変換先は総称型を含む宣言の型とし、型変数は Bean の実際のクラスで解決する。

1. null は、変換先がプリミティブ型ならエラー、`Optional`・`OptionalInt`・`OptionalLong`・`OptionalDouble` なら空の値、それ以外は null。
2. 配列・コレクション・マップ以外で、変換先の型のインスタンスならそのまま渡す。
3. Spring の `ApplicationConversionService` で変換する。対象アプリが登録した変換は使わない。
4. 3 ができなければ、Jackson で変換する(`{val1: 1, val2: 2}` から record や POJO を作れる)。
5. どちらもできなければエラー。

書き間違いに気付けるよう、値が黙って変わる変換はエラーにする。小数部のある数値や `NaN` から整数、範囲を超える数値、数値から真偽値、空文字から文字列以外、配列・コレクションから単独の値や文字列、時差や時刻を捨てることになる日時の文字列、オブジェクトの未知の項目が当たる。

コレクションの要素やオブジェクトの項目に入れた Java のオブジェクト(`{customer: found, quantity: 1}` の `found` など)にも、2 を当てはめる。日時や列挙型などの標準の型も、Jackson の注釈の付いた型も同じとする。変換先の型のインスタンスでなければ、JSON にして作り直す。ただし、次のものは扱いが異なる。

- `Optional`・`AtomicReference`・`Map.Entry` は、中身を取り出して変換する(中身の型が合っているかを確かめられないため)。中身には 2 を当てはめる。
- `JsonNode` と、独自の読み手(`@JsonDeserialize(using = …)`)で読む型には、内側の Java のオブジェクトもすべて JSON にして渡す。
- 既存の値へ読み込む項目(`@JsonMerge`)と、static でない内部クラスの項目には、オブジェクトを差し替えず、項目の値を写す。
- 番号で参照する型(`@JsonIdentityInfo`)では、そのまま渡したオブジェクトを、ほかの項目から番号で参照できない(エラーになる)。

文字列から `OffsetDateTime`・`ZonedDateTime` へは、時差を保って変換する。JavaScript の `Date` から `LocalDate`・`LocalTime`・`LocalDateTime` へは、対象アプリの既定のタイムゾーンで変換する(`new Date(2026, 0, 2)` は 2026-01-02 になる)。コレクションの要素やオブジェクトの項目でも同じとする。

### 3.4 呼出し

- スクリプトの値から引数の並びを作る。「値なし」は引数0個、配列・`List` は各要素、それ以外(null を含む)は1個とする。個数がメソッドの引数の数と違えば `ARGUMENT_MISMATCH`。
- Bean は DI コンテナから取得したもの(プロキシ)に対して呼ぶため、スタブやトランザクションなどのアスペクトも効く。プロキシで横取りできないメソッド(private、final、別のパッケージの公開していないメソッド)は、プロキシの内側の実体に対して呼ぶ。
- 可視性は問わない。静的メソッドも呼べる(その場合 Bean は要らない)。

### 3.5 スタブ

- キーは「登録時に指定したクラス + 正規の表記のメソッド + 名前」。名前はなくてもよい。スレッドセーフに保持し、再起動で消える。
- 横取り点では、その呼出しに合うスタブを、次の順に並べる。登録した順にはよらない。
  1. 名前のあるもの。名前のないものは、どのクラスに登録したものでも最後にする。
  2. 登録時のクラスが、呼出しの対象のクラスに近いもの。対象のクラス、スーパークラス、インタフェース(プロキシが実装するものを含む)の順。
  3. 同じクラスの中では、名前の順(文字コードの順)。
- 先頭のスタブだけを動かす。そのスクリプトが `proceed()` を呼ぶと、次のスタブを動かし、なければ元の処理を行う。`proceed()` を呼ばなければ、その先は動かない。登録がなければ、元の処理を行う。

```text
charge("B", 800) を呼んだとき
  1. @注文A   if (arg0 === "A") return {…}   合わないので proceed()
  2. @注文B   if (arg0 === "B") return {…}   合うので、ここで返す
  3. (名前なし) 手で書いたもの               動かない
     元の処理                                動かない
```

- スクリプトの値を戻り値型へ変換して返す。`void` のメソッドでは値を捨てる。変換できなければ実行時例外にする。`Optional` を返すメソッドでは、null が「該当なし」(空の `Optional`)になる。`Java.type("java.util.Optional").empty()` とも書ける。
- `void` でないメソッドで、スクリプトに値がなければ(最上位が `undefined`)、失敗にする。`if` に `else` がないときや、`const` で終わるときなど、条件に合わないときの `proceed()` の書き忘れを、null と見分けるためである。
- `proceed()` で次のスタブか元の処理を動かせる。元の引数のまま、同じスレッドで動き、その戻り値を返す。次のスタブの値は、戻り値型へ変換してから渡す。呼ばなくても、何度呼んでもよい。引数を渡すとスクリプトのエラーになる。元の処理の中で、ほかのスタブや同じスタブが動いてもよい。
  - スクリプトの値が `proceed()` の返した値そのものなら、変換せずに返す。コレクションを写し直したり、遅延読込みを起こしたりしない。
  - 次のスタブや元の処理が投げた例外は `catch (e)` で捕まえられる(`e instanceof Java.type("java.io.IOException")`、`e.getMessage()`)。捕まえないか、`throw e` で投げ直せば、同じ例外が呼出し元へ届く。
- スクリプトが Java の例外を投げたら、その例外をそのまま呼出し元へ投げる。JavaScript のエラーは実行時例外にする。
- メソッドの宣言にないチェック例外を投げると、Spring のプロキシが `UndeclaredThrowableException` に包む。
- 実行内容を TRACE で、スクリプトの失敗を WARN でログに出す。対象アプリが例外を捕まえて別の結果にすると、理由がほかに出ないためである。失敗の回数と最後の理由は、スタブの一覧にも示す。
- 引数が `int` と `Integer` のように違うだけの同じ名前のメソッドが両方あると、Spring の CGLIB のプロキシが取り違えることがある(Spring Framework 7.0.10 と 7.1.1 で確認)。どちらかを、総称型の親やインタフェースで宣言しているか、親から継承しているときに起きる。一方を呼んでももう一方が動き、スタブも記録も、動いたほうのものになる。スタブに限らず、`@Transactional` などでプロキシになったときも同じである。JDK プロキシでは起きない。CGLIB のプロキシで避けるには、メソッドの名前を分ける。

対象アプリは、次の形のアスペクトを1つ用意する。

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

### 3.6 スクリプトファイル

```text
stub-samples/
└── cherry.sidedoor.demo.SampleService/
    ├── toBeStubbed1(Integer,Integer).js
    ├── toBeStubbed1(Integer,Integer)@注文A.js   同じメソッドの、名前のあるスタブ
    └── toBeStubbed2.js
```

- ルートのディレクトリを再帰的に走査し、名前が `.js` で終わる通常ファイルを、パスの辞書順に処理する(UTF-8)。それ以外のファイルは無視する。シンボリックリンクはたどる。
- 直接の親ディレクトリ名がクラス名、`.js` を除いたファイル名が[メソッドの指定](api.md#メソッドの指定)になる。`@` があれば、最初の `@` より後ろが、スタブの名前になる(`@` は Java の識別子に使えないので、メソッドの指定には現れない)。`@` の後ろに何もなければ、書き忘れとみて、失敗にする。
- 呼出しでは、名前は、同じメソッドのファイルを複数置くために使え、API には送らない。
- 先頭から続くコメント行(`//`)と空行の中に `// @bean: 名前` があれば、呼出しの Bean 名とする(スタブでは無視する)。
- 対象のメソッドが決まらない、構文エラーがあるなどのファイルは、失敗として報告し、残りを続ける。

登録済みのスタブは、`GET /stub-archive` で、この配置の ZIP として取り出せる。展開したディレクトリを一括登録すると、同じスタブになる。

対象アプリの中からは `StubFileLoader#load(Path)` で一括登録する。失敗したファイルは WARN で出し、結果(ファイルごとの成否)を返す。ディレクトリがないなど走査自体ができないときは `IOException` を投げる。

### 3.7 Spring Security・Spring Data JPA・DevTools との組合せ

主な点は `integration` のテストで確かめている。

#### Spring Security

> **`/sidedoor/**` を許可する前に、必ず共有キー(`sidedoor.api.key`)を設定する。** 許可すると、API を守るのは共有キーだけになる。共有キーは自動では付かず、設定しなければ、接続できる人はだれでも任意のコードを実行できる(起動時に WARN を出すだけで、拒否はしない)。以下の設定例は、どれも共有キーがあることを前提とする。

基本の設定は[ユーザガイド](guide.md#14-spring-security-の設定に加える)のとおり。許可だけして CSRF 保護の対象から外さないと、GET だけが通る。

- Spring Security が拒否した要求は、構成により 401・403、またはログイン画面への 302 になる。API のエラーと違って本文に `code` がないので区別できる。cli は HTTP ステータスと本文を示し、webconsole は `BACKEND_UNAUTHORIZED` の説明を共有キーの誤りと分ける。
- 共有キーの検証は Spring Security より前に行う。キーが違えば、許可の設定によらず API の 401 `UNAUTHORIZED` になる。
- 文字列で書いたパスを、Spring Boot は `spring.mvc.servlet.path` の下のものとして扱う。この設定を変えているアプリでは、文字列の代わりに `PathPatternRequestMatcher.withDefaults().matcher("/sidedoor/**")` を渡す。

`SecurityFilterChain` が複数あるときは、専用のものを最優先に置く(**共有キーを設定してから加える**)。

```java
@Bean
@Order(1)
SecurityFilterChain sidedoorSecurityFilterChain(HttpSecurity http) {
    return http
            .securityMatcher("/sidedoor/**")
            .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
            .csrf(csrf -> csrf.disable())
            .build();
}
```

**自分で `SecurityFilterChain` を定義していないアプリに、これだけを加えてはならない。** Spring Boot の既定の構成が働かなくなり、ほかのすべてのパスの保護がなくなる。ほかのパスを保護する `SecurityFilterChain` も併せて定義する。

`WebSecurityCustomizer` の `ignoring()` で外してもよいが、匿名の認証も設定されず、認可の付いたメソッドの例外が `AuthenticationCredentialsNotFoundException` に変わる。

`@PreAuthorize` などの認可が付いたメソッドは、認証なしでは `THREW` になる。引数のスクリプトで認証を設定すれば呼び出せる。設定した認証は、要求の終わりに Spring Security が消すので、次の要求には残らない(`ignoring()` で外したときも同じ)。

```javascript
const Holder = Java.type("org.springframework.security.core.context.SecurityContextHolder");
const Token = Java.type("org.springframework.security.authentication.UsernamePasswordAuthenticationToken");
const Authorities = Java.type("org.springframework.security.core.authority.AuthorityUtils");
const context = Holder.createEmptyContext();
context.setAuthentication(Token.authenticated("admin", null, Authorities.createAuthorityList("ROLE_ADMIN")));
Holder.setContext(context);
[]   // ここに引数を書く
```

#### Spring Data JPA

- `className` にはリポジトリのインタフェースを指定する。継承したメソッドの、エンティティや主キーの引数は、消去した型の `Object`(`save(Object)`、`findById(Object)`)でも、リポジトリの型引数の実際の型(`save(Product)`、`findById(Long)`)でも指定できる。応答の `method` とスタブのキーは消去した型の表記のままで、実際の型は `/methods` の `actualMethod` で分かる。値は、実際のエンティティや主キーの型へ変換する。
- `Sort` と `Pageable` の引数は Java の型で作る(例 `Java.type("org.springframework.data.domain.PageRequest").of(0, 20)`)。
- エンティティはオブジェクトリテラルから作れる。関連には、スクリプトで読み込んだエンティティをそのまま入れられる(例 `[{customer: appctx.getBean("customerRepository").findById(1).get(), quantity: 1}]`)。
- API はトランザクションの外で結果を JSON にするので、読み込んでいない関連があると `serializationError` になる(原因は `LazyInitializationException`)。双方向の関連を読み込んであるときは、循環するため入れ子の深さの上限でエラーになる。
  - 依存に `tools.jackson.datatype:jackson-datatype-hibernate7`(版は Spring Boot が管理する)を加えると、読み込んでいない関連を null にする。Spring Boot は対象アプリ自身の JSON にもこれを使う。避けるには `spring.jackson.find-and-add-modules=false` とする(API には効いたまま)。
  - このモジュールを加えると、JPA の `@Transient` の項目が JSON に出なくなる。引数とスタブの戻り値の変換ではこのモジュールを使わないので、リテラルに書いた `@Transient` の項目の値は渡る。
  - 循環は `@JsonIgnore` などで断つ。または、必要な項目だけを移した値を返すメソッドを呼ぶ。
- リポジトリのスタブの横取り点は、`execution(* com.example.repository..*(..))` のようにインタフェースのパッケージで書ける。継承したメソッドにも当たる。`within` は実装のクラスで判定されるので当たらない。
- リポジトリの `default` メソッドの中からの呼出しは、プロキシの内側で行われるので、スタブは効かない。

スタブと、認可(`@PreAuthorize`)・トランザクション(`@Transactional`)の順は、アスペクトの `@Order` で決まる。

| `StubAspect` | サービスのスタブ | リポジトリのスタブ |
| :--- | :--- | :--- |
| `@Order` なし(ユーザガイドの形) | 認可とトランザクションの開始の後に動く。認可されなければスタブに届かない | 対象のリポジトリ自身のトランザクションより前に動く。呼出し元のトランザクションの中では動く |
| `@Order(Ordered.HIGHEST_PRECEDENCE)` | どちらも動かさずに値を返す | 同上 |

`@Cacheable` も、`@Order` がなければ、スタブより先に動く。スタブの値がキャッシュに残って、解除した後も返り続けたり、すでにキャッシュにある値にはスタブが効かなかったりする。`HIGHEST_PRECEDENCE` なら、キャッシュに触れずに値を返す。

スタブが投げた例外は、元のメソッドが投げた例外と同じに扱われる。実行時例外なら、呼出し元のトランザクションが取り消される。

#### 更新を取り消して、同じリクエストを何度でも実行する

脆弱性診断のように同じ更新を繰り返すと、2回目から重複キーなどで失敗することがある。次のスタブは、元の処理を最後まで動かし、データベースの更新だけを取り消す。

```javascript
const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
const result = proceed()
tx.flush()            // JPA で、まだ送っていない SQL を送る
tx.setRollbackOnly()  // 更新だけを取り消す
result
```

- **最も外側の `@Transactional` のメソッドに登録する。** 外側に別のトランザクションがあると、その全体が取り消され、外側を確定するときに `UnexpectedRollbackException` になる。
- `const tx = …` は `proceed()` より先に書く。スタブがトランザクションの外で動いていれば、元の処理を動かす前に `NoTransactionException` で止まる。後に書くと、更新が確定してから止まる。
- `tx.flush()` を書かないと、JPA では SQL を送らないまま取り消すことがあり、重複キーなどのエラーも起きない。
- `StubAspect` に `@Order` がないとき(スタブがトランザクションの中で動くとき)の書き方である。次のどちらかでは、スタブはトランザクションの外で動くので、代わりに、下のように外側のトランザクションを作る。中のトランザクションは、それに参加して、まとめて取り消される。
  - `@Transactional` を使わず、メソッドの途中だけを `TransactionTemplate` でトランザクションにしている。そのメソッドに登録する。
  - `StubAspect` に `HIGHEST_PRECEDENCE` を指定している。

```javascript
const manager = appctx.getBean(Java.type('org.springframework.transaction.PlatformTransactionManager').class)
const Template = Java.type('org.springframework.transaction.support.TransactionTemplate')
new Template(manager).execute(tx => {
    const result = proceed()
    tx.flush()
    tx.setRollbackOnly()
    return result
})
```

- トランザクションマネージャーが複数あり、`@Primary` もなければ、`getBean` が失敗する。元の処理を動かす前なので、何も更新されない。更新に使うものを、Bean の名前で選ぶ。
- 1つのメソッドが、続けて複数のトランザクションを使っていても、1つにまとまる。途中で確定しなくなるだけで、メソッドは最後まで動く。
- 「トランザクションの中で呼ばれたら例外を投げる」処理(メールの送信など)が中にあると、その例外で失敗する。外部への作用なので、その処理も別のスタブで差し替える。

更新そのものが失敗するとき(すでにあるキーの登録など)は、例外を捕まえて代わりの値を返せば、成功とみなせる。登録する場所は同じで、更新の取消しも要る。取り消さなければ、確定に失敗する。

```javascript
const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
let result
try {
    result = proceed()
    tx.flush()
} catch (e) {
    if (!(e instanceof Java.type('org.springframework.dao.DataIntegrityViolationException'))) throw e
    result = {id: 0, name: arg0}   // 代わりの戻り値
}
tx.setRollbackOnly()
result
```

例外を捕まえるスタブを内側のメソッドに登録し、外側のトランザクションを確定させたいときは、次の制約がある。

- Spring Data のリポジトリでは確定できない。例外を捕まえても、リポジトリ自身のトランザクション処理が取消しの印を付けているので、`UnexpectedRollbackException` になる。また、`save` の中ではまだ SQL が送られていないことがあり、そのときの例外は、捕まえられずに外側の確定で起きる。
- `JdbcTemplate` を使う DAO のように、自身のトランザクションを持たないものなら確定できる(H2 で確かめた)。

ほかの限界は次のとおり。

- 採番(シーケンス)は戻らない。更新は、後のリクエストからは見えない。
- 取り消すと、エンティティは `EntityManager` から切り離される。`spring.jpa.open-in-view` に頼って、トランザクションの後で遅延読込みをするアプリでは、`LazyInitializationException` になる。

次は、`integration` では確かめていない一般的な事実である。

- 別のトランザクション(`REQUIRES_NEW`、別のスレッド、別のデータベース)の更新と、メールの送信や外部の API の呼出しなど、データベースの外への作用は戻らない。確定した後に動く処理(`@TransactionalEventListener` の既定など)は動かない。
- JDBC や既定の設定の MyBatis では、SQL をその場で送るので、`tx.flush()` は要らない(書いても何も起きない)。
- PostgreSQL などは、SQL のエラーの後に同じトランザクションを続けられない。DAO で例外を捕まえても、その後の SQL は失敗する。

#### DevTools

- 設定は要らない。core が jar のとき(再起動用のクラスローダーの親に載る)も、クラスのディレクトリのとき(再起動用のクラスローダーに載る)も、対象アプリのクラスを再起動用のクラスローダーで解決する。
- 再起動すると、API で登録したスタブは消える。残したいものはファイルに置き、起動時に一括登録する(§3.6)。
- 再起動の後に残る GraalVM の `Engine` は直前の1世代だけで、積み重ならない。

### 3.8 呼出しの記録と比較

1回目は成功し2回目は失敗するリクエストを比べ、どのメソッドにスタブを当てればよいかの見当を付けるためのもの。応答の形と項目の意味は [api.md §6](api.md#6-呼出しの記録) にある。

1. 記録を始め、同じリクエストを2回送り、2つの記録を比べる。
2. `outsideCalls` がなければ、`suggested` の示すメソッドを、1回目と同じ結果になるスタブで差し替えてみる。スクリプトは記録から作れる([記録からのスクリプト](#記録からのスクリプト))。
3. `outsideCalls` があれば、トランザクションの確定時などに失敗している。このとき `suggested` は、採番の違いなどを指すことが多い。`uncompared` か `truncated` があるときは、その呼出しに手がかりが隠れていることがある。`rollbackPoints` のメソッドに、[更新を取り消すスタブ](#更新を取り消して同じリクエストを何度でも実行する)を登録する。

#### 記録

- スタブが動いた呼出しでは、結果を差し替えたか(`replaced`)も残す。`proceed()` の結果をそのまま返したとき、`proceed()` が投げた例外をそのまま伝えたとき、戻り値のないメソッドで `proceed()` が正常に戻ったときは、差し替えていないとみなす。更新だけを取り消すスタブも、これに当たる。
- トランザクションを始めたか、中で始まったメソッドが正常に戻ったときは、そのトランザクションが取消しになっているか(`rolledBack`)も残す。更新だけを取り消すスタブを当てたリクエストは、成功と返っても更新が残らないので、本物の成功と見分けるためである。スタブによるか、アプリ自身が `setRollbackOnly()` を呼んだかは区別しない。調べられないときは、付けないだけで、元の処理は続ける。例外で終わったときは、取り消すかどうかが例外の種類の設定で決まるので、付けない。
  - 参加した内側のメソッドが取消しにしたときも、始めたメソッドに付く。この場合は確定で失敗するので、失敗したリクエストにも付くことがある。`REQUIRES_NEW` の内側だけが取り消されたときは、内側の呼出しにだけ付く。
  - メソッドが戻った後に決まる取消し(確定時の失敗、失敗した `Future` を返したときなど)には付かない。
- スタブと同じ横取り点(`StubInterception#around`)を通った呼出しを、スタブの登録によらず、すべて記録する。§3.5 のアスペクトのほかに、対象アプリが用意するものはない。スタブの `proceed()` の中の呼出しは、その内側に入る。
- リクエストとの対応付けは、Spring Security などのフィルタより外側に置いた Servlet フィルタで行う。認証のフィルタなどが返した応答も、そのステータスで記録する。
- リクエストの内容を見分ける手がかりは、コントローラから直に呼んだ処理の引数とする。認証で利用者を読む呼出しは、どのリクエストでも同じになるので、コントローラに入る前の呼出しは見ない。コントローラに入る時点は、Spring MVC のインターセプタを最後の順番で登録して知る。Spring MVC を通らないリクエストと、コントローラの中の呼出しがないリクエストでは、全体を見る。
  - 引数の値を1つずつ、場所と値の短いハッシュ値にして、記録と一緒に持つ。入れ子のオブジェクトと並びの中もたどるので、注文番号が要求の内側にあっても見分けられる。追跡用の ID のように毎回変わる値が混ざっていても、ほかの値で比べられる。小さいので、写しを消した古い記録でも比べられる。選び方は [api.md](api.md#比べる2つの記録の選び方) にある。
  - 一覧に示す呼出し(`firstCall`)は、内側の呼出しが最も多いものとする。利用者や接続元を調べるだけの補助の処理が、先に呼ばれることがあるためである。
- 非同期の処理(`Callable` など)では、処理が終わったときのステータスを残す。エラー画面への転送も同じリクエストの続きとして、その中の呼出しと、エラー画面が決めたステータスを残す。続きがあるかどうかは前もって分からないので、いったん残した記録を、続きが終わったときに置き換える。
- `className` と `method` は、登録すればその呼出しに効くことを、スタブと同じ判定で確かめて選ぶ。§3.5 の横取り点と同じ順にたどるが、Bean の一覧(`/beans`)と同じ名前になるよう、利用者が定義したクラスを優先する。リポジトリや Mapper では、実装クラスやプロキシではなく、そのインタフェースになる。
- `transaction` は `TransactionSynchronizationManager` から得る。その名前が、呼び出したメソッドに `@Transactional` が付ける名前と同じで、外側の呼出しのものと違えば、そのメソッドが始めたとみなす。
- `TransactionTemplate` のトランザクションには、名前がないことが多い。そこで、呼出しが始まった時点でトランザクションが動いていて、1つ外側の呼出しが始まった時点では動いておらず、その呼出しが自分で始めたのでもなければ、外側の呼出しの中で始まったとみなす(`transactionInside`)。取消しになったかは、そのトランザクションに `TransactionSynchronization` を登録し、終わったときの知らせで調べる。
- 引数と結果の要約と写し、記録の追加のどこで失敗しても(`LinkageError` などのエラーを含む)、元の処理の戻り値と例外はそのまま渡す。記録していないときの負担は、フラグを調べる分だけである。

#### 値の要約

アプリやフレームワークのクラスのメソッドは、間接にも呼ばない。

| 値 | 要約 |
| :--- | :--- |
| 文字列 | 引用符で囲む。100文字を超えれば切り、全体の長さを添える(`"aaa…"(全250文字)`) |
| 数値、真偽値、日時、列挙型、`UUID`、`URI` など | そのままの表記。列挙型は定数の名前 |
| `Optional` | `Optional.empty`、`Optional[…]` |
| 標準のコレクション、マップ、配列 | `[1, 2]`、`{"a"=1}`。10件を超えれば切り、全体の件数を添える(`[…, …(全50件)]`)。入れ子は2段まで並べ、その内側は件数だけにする(`List(3件)`) |
| アプリやフレームワークのクラス | 単純名と、直に読んだ項目(親のクラスのものが先、20個まで)。`Customer{id=1, name="bob", orders=PersistentBag}` |
| 項目の値 | 標準の型は上と同じ。コレクションは件数だけ、ほかは型の名前だけにする |
| 標準のもの以外のコレクション(`PersistentBag` など) | 型の名前だけ。空かどうかも調べない |
| プロキシ、ラムダ式 | `Customer(プロキシ)`、`Supplier(ラムダ式)`。項目を読んでも、元のオブジェクトの値は得られないため |
| そのほかの標準のクラス(`Stream`、`InputStream` など) | 型の名前だけ |

- 1つの値の全体は500文字まで。切った箇所には `…` が付く。
- 標準のクラスでも、`Collections.unmodifiableList` のように別のコレクションを包むものは、型の名前だけにする。`size()` を呼ぶだけで、包んだコレクションの遅延読込みが起きうるためである。`List.of`、`List.copyOf`、`Stream#toList` の結果は並べる。
- 調べられなかった部分は、`Customer(要約できません: NoClassDefFoundError)` のように理由を示す。
- Hibernate のバイトコード拡張で遅延読込みにした項目があるエンティティでは、null・0・false の項目を `?` とする。読み込んでいないだけなのか、本当にその値なのかを区別できないためである。
- 例外のメッセージだけは、アプリのクラスの `getMessage()` を呼んで得る(1000文字まで)。
- `JdbcTemplate` が返す `LinkedCaseInsensitiveMap` は、中身を自分で持つので、標準のマップと同じように並べる。

#### 秘密の値

パスワードのような秘密の値は、記録するその場で `***(a1b2c3)` の形の印に置き換え、要約にも写しにも残さない。

- かっこの中は、値と、起動のたびに変わる鍵から作った短いハッシュ値(HMAC-SHA256 の先頭3バイト)である。同じ値かどうかは比べられるので、パスワードが違うために失敗したことなどは、比較でも分かる。印から値を探し当てることはできない。
- 設定(`sidedoor.recording.mask`)の名前のどれかを、名前に含むものを隠す。大文字と小文字、`_` や `-` の違いは見ない。設定した名前は既定の名前を置き換えるので、足すときは既定の名前も書く(`password,passwd,pwd,passphrase,secret,token`)。

| 見分け方 | 隠すもの |
| :--- | :--- |
| 引数、項目、マップのキー、クエリのパラメータの名前 | null・空・0・真偽値・列挙型のほかの値。値を1つだけ包んだ型(`Password{value}` など)は全体を隠す。ほかのオブジェクトでは、その文字列の項目を隠す |
| メソッドかクラスの名前(`PasswordEncoder#encode(raw)` など) | 引数と戻り値の文字列。隠すと分かる名前の引数か、秘密の値を持つオブジェクトの引数がほかにあれば、引数は隠さない |
| オブジェクトの型の名前(`PasswordHistory{digest}` など) | 文字列の項目。隠すと分かる名前の項目がほかにあれば、隠さない |
| 値の形 | bcrypt や Argon2 などのパスワードのハッシュ値、`{noop}` などの接頭辞の付いたもの、署名付きのトークン(JWT)。例外のメッセージの中にあるものも、その部分だけを隠す |

- メソッドやクラス、型の名前だけから隠すときは、`mail`、`user`、`login`、`account`、`name` を含む名前と、`id`、`ip` で終わる名前の値を残す。リクエストを見分けるのに要ることが多いためである。
- 引数の名前は、コンパイル時の `-parameters` で残ったものを使う。Spring Boot の Gradle と Maven のプラグインは、既定で付ける。なければ、引数の名前では見分けられない。
- 隠した値は、スクリプトの条件にも結果にも使わない。オブジェクトの項目なら、その項目だけを除いて `notes` に示す。戻り値そのものか、その中の並びの要素なら、`SCRIPT_UNAVAILABLE` になる。
  - パスワードを照合する処理では、ハッシュ値の入っていない利用者を返すスタブになり、照合に失敗する。繰り返すには、[更新を取り消すスタブ](#更新を取り消して同じリクエストを何度でも実行する)を使うか、テスト用のデータだけを扱う環境で、設定を空にする。
- 見分けられないものがある。名前から分からない平文、文字列の中に埋め込まれた平文(JSON の本文、例外のメッセージなど)、パスの中の値である。`StubInterception` のログ(TRACE)に出る引数と戻り値も隠さない。

#### 記録からのスクリプト

要約は途中で切ってあるので、それとは別に、戻り値の写しを呼び出したその場で残す。写し方は要約と同じで、アプリやフレームワークのクラスのメソッドを呼ばず、項目を直に読む。`/record-script` は、写しから JavaScript を作り、評価して、スタブと同じ規則(§3.3)で戻り値の型へ変換し、もう一度写しを作って記録と比べる。違う点があれば `notes` に示す。

- 値は `{id: 1, name: "bob", since: "2026-01-02"}` のように、手で書くのと同じ形にする。それで記録と違えば(宣言の型が `Object` のときなど)、標準の型の値を `Java.type("java.time.LocalDate").parse("2026-01-02")` のように Java の型で書いた形も試す。それでも違えば、`make`(§3.2)で項目へ直に入れて作る形も試し、違いの最も少ないものを使う。`make` は、なければ同じにならないクラスだけに使う。
- `byte[]` は、ハッシュ値や文書のように、まとまって1つの値を表すことが多いので、並びではなく Base64 の文字列で書く。条件では、中身を比べる。
- 例外は、メッセージだけを渡すか、引数のないコンストラクタで作る。原因の例外(`getCause()`)や独自の項目(状態コードなど)は再現しないので、記録にあれば `notes` に示す。
- 戻り値のないメソッドでは、元の処理を行わない。採番した ID を引数のオブジェクトに入れるような、引数への作用は再現しない。記録するとき、正常に戻った後に引数の項目をもう一度読み、変わった項目があれば `notes` に示す。スタブを当てると、ID が null のまま先へ進むような失敗に、気付けるようにするためである。
- 確かめるときに、対象アプリのクラスのコンストラクタと setter が動く。
- 記録と同じ引数のときだけ結果を返し、記録にない引数では `proceed()` を呼ぶ。別の注文などの処理に、記録した値が紛れ込むのを防ぐためである。
  - 条件に使えるのは、標準の1つの値(数値、文字列、日時、列挙型、256バイトまでの `byte[]` など)と null の引数、それに、アプリのクラスのオブジェクトの引数が直に持つ、標準の1つの値である。メールアドレスの型のように、標準の値を1つだけ包んだものは、中の値を使う(`arg0?.email?.()?.value?.()`)。項目は標準の値で、取得メソッドが、それを包んだレコードを返すときも同じである。
  - オブジェクトの中の値は、値と同じ名前の公開の取得メソッド(`orderNo()`、`getOrderNo()`、`isPaid()`)か公開の項目で読めるものを、`arg0?.orderNo?.() === "A-001"` のように使う。取得メソッドは、スタブが動くときにスクリプトから呼ぶ。記録するときは呼ばない。引数の宣言の型が、記録したクラスそのものでないとき(`Object` やインタフェースなど)は、`arg0 instanceof Java.type("a.b.OrderPlaced")` のように、クラスも条件に加える(公開されていないクラスは、名前で比べる)。
  - オブジェクトの項目は、すべての引数を通して、それより先に始まった、コントローラから直に呼んだ処理の引数(オブジェクトなら、その中の値)と同じ値のものがあれば、それだけを使う。金額や状態のように処理の途中で決まる値を条件にすると、ほかのスタブを替えただけで効かなくなるためである。なければ、使える項目を、合わせて10個まで使う。同じメソッドの結果が呼出しによって違うときは、分けられるよう、使える項目をすべて使う。使った項目とクラスは、スクリプトのコメントに示す。その処理と同じ文字列や UUID を持つのに、取得メソッドがなくて読めない項目があれば、残りの項目を絞らずに使い、別の内容のリクエストにも効くおそれを `notes` に示す。
  - コレクション、入れ子の内側のオブジェクト(上の、1つだけ包んだものを除く)、プロキシの値は使えない。1つのリクエストの中で、同じ引数に違うクラスのオブジェクトや null が渡されているときも、その引数は使えない。公開されていないクラスの値は、公開された親クラスの取得メソッドで読めるものだけを使える。
  - 取得メソッドが、項目と違う値(加工した値など)を返すクラスでは、条件が成り立たず、スタブが効かない。記録するときに取得メソッドを呼ばないので、前もっては分からない。
  - 比べた相手の呼出しが分かるときは、値の違う引数や項目を条件に含めない。現在時刻や採番した値のように、毎回変わる引数を条件にすると、スタブが効かなくなる。含めなかった引数は、スクリプトのコメントに示す。
  - 日付と日時は、リクエストの内容に同じ値がなければ、条件に含めない。今日の日付を渡す処理では、2回とも同じ日なら値が同じなので、条件に残すと、翌日から黙って効かなくなる。日付だけで結果が分かれているときは、外すと違う結果を返すので残し、そのことを `notes` に示す。
  - リクエストを見分ける値(コントローラから直に呼んだ処理の、最初の文字列)が、呼出しの引数になければ、`warnings` で知らせる。在庫を減らす処理のように、商品と数量しか受け取らない呼出しのスタブは、別の注文にも効くためである。顧客や数量のように、後ろにある値だけがないときは、注意が多くなって読まれなくなるので、知らせない。
  - 条件にできる引数がなければ、いつもその結果を返す。記録した結果がすべて同じで、引数の組が50を超えるときも、いつも返す。いつも返すことは、スクリプトのコメントに示す。
- 別のリクエストの分は、別のスタブにする。勧める名前(`name`)は、条件に使う引数の値をつなげたもの(`A-001,800.00` など)なので、内容の違うリクエストの分とは別の名前になり、同じ引数の分を作り直せば置き換わる。合わない引数では `proceed()` で次へ進むので(§3.5)、手で書いたスタブとも一緒に使える。
  - いつも返す形には、名前を付けない。最後に動くので、ほかのスタブを隠さない。
  - 名前には引数の値が入る。登録すると、スタブ一覧、ファイル名、監査ログに出る。隠した値は条件に使わないので、入らない。
- 1つのリクエストの中で同じメソッドが何度も呼ばれていれば、引数の組ごとに分ける(同じ結果のものはまとめる)。結果が違うのに正しく分けられないことがあれば(使えない引数がある、引数の型が呼出しによって違うなど)、`notes` に示す。

```javascript
// 記録 #12 の findByCode(String) と同じ結果にする
const recorded = () => {
  if (arg0 === "A1") return {id: 1, code: "A1"}
  if (arg0 === "B2") return null
  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む
}
recorded()
```

写せない・作れないものは次のとおり。

- 隠した値([秘密の値](#秘密の値))は写さない。
- 要約で型の名前だけになるもの(プロキシ、`PersistentBag`、`Stream`、`AtomicInteger` など)、JDK のクラスを継承したアプリのクラス(親の持つ値を読めないため)、循環した参照、10段を超える入れ子、10,000文字を超える文字列、7,500バイトを超える `byte[]`、1,000件を超えるコレクションとほかの配列は写さない。オブジェクトの項目にあれば、その項目だけを除いて `notes` に示す。戻り値そのものか、その中の並びの要素にあれば、`SCRIPT_UNAVAILABLE` になる。
- 引数は、標準の1つの値と、アプリのクラスのオブジェクトが直に持つ標準の1つの値だけを写す。上限は、1つの引数で約1,000個、1つのリクエストで約20,000個とし、戻り値を写せる数を減らさないよう、別に数える。
- 写す値の数の上限は、1つの項目で約1,000個、1つの戻り値で約2,000個、1つのリクエストで約20,000個とする。超えた分は、写しの代わりに、中身から作った短いハッシュ値だけを残す。スクリプトは作れないが、同じ中身かどうかは比べられる。ハッシュ値を作るのは、1つの値で約50,000個、1つのリクエストで約100,000個までとし、それも超えたら `uncompared` に示す。すべての記録を合わせて約500,000個(数十MB)を超えたら、古い記録から写しだけを消す。
- エンティティは、`EntityManager` の管理下にない、新しいオブジェクトになる。
- 写せない項目を必須とするクラスは作れない(コンストラクタが null を断るなど)。スクリプトは返し、理由と、写せなかった項目を `notes` に示す。
- 記録と同じ結果にそろえるだけなので、原因がほかにあれば、要求は成功しない。更新そのものが失敗するときは、[更新を取り消すスタブ](#更新を取り消して同じリクエストを何度でも実行する)を使う。

#### 限界

- 見えるのは、アスペクトの範囲にあるメソッドだけである。範囲の外で結果が食い違うと、それを呼び出した側のメソッドが候補になる。末端(リポジトリ、Mapper、DAO)も範囲に入れると、原因に近い場所が分かる。同じ Bean の中の呼出し(`this.method()`)や、リポジトリの `default` メソッドの中からの呼出しは、範囲に入れても見えない。
- 別のスレッド(`Callable` の中、`@Async`、`CompletableFuture`)の呼出しは記録しない。記録した呼出しが1つもなければ、そのリクエストも残らない。
- `StubAspect` に `@Order(Ordered.HIGHEST_PRECEDENCE)` を付けると、トランザクションを始める前に記録するので、始めたメソッドの `transaction` は付かず、`transactionInside` になる。確定時の例外は、そのメソッドの例外として見え、`outsideCalls` は付かない。
- リポジトリ自身が始めるトランザクションは、横取り点より内側にあるので(§3.7)、`transaction` にも `rollbackPoints` にも現れない。`TransactionTemplate` のトランザクションは、その中の呼出しを1つも記録していなければ現れない。リポジトリや DAO もアスペクトの範囲に入れると分かる。
- 1000件を超える呼出しは記録しないので、`truncated` の付いた記録では、その先の違いは分からない。
- 値は、要約と、スクリプトのために残した写し([記録からのスクリプト](#記録からのスクリプト))で比べる。写せないもの(プロキシ、`PersistentBag` など)の中身の違いは分からない。片方だけを写せなかったときも、写す量の上限のように値によらない理由のことがあるので、違いとはしない。写しを消した古い記録は、要約だけで比べるので、切った部分の違いは分からない。型の名前だけにしたコレクションは、空でも `PRESENCE` の違いにならない。
- 並べ替えのない集合を順に処理するなど、呼び出す順が毎回変わる処理では、順の入れ替わった呼出しが、片方だけの呼出し(`CALL`)として現れる。

## 4. cli

```text
java -jar java-sidedoor-cli.jar [共通オプション] <コマンド>

invoke DIR...            ファイルごとにメソッドを呼び出す
stub put DIR...          ファイルごとにスタブを登録する
stub remove DIR...       ファイルに対応するスタブを解除する
stub show DIR...         ファイルに対応するスタブの登録内容を表示する
stub list [--class NAME]   登録済みのスタブを一覧する
stub clear [--class NAME]  登録済みのスタブを一括解除する
record start             リクエストの記録を始める
record stop              記録を止める(記録は残る)
record status            記録しているかと、隠す値の名前を表示する
record list              記録したリクエストを、新しい順に一覧する
record show ID           1つの記録の、呼出しの一覧を表示する
record compare [--base ID] [--target ID]  2つの記録を比べる
record stub DIR [--base ID] [--target ID] [--difference N | --rollback] [--always] [--force]
                         比べた結果から、スタブのファイルを作る
record clear             記録をすべて消す
```

| 共通オプション | 内容 |
| :--- | :--- |
| `--url URL` | 接続先。既定は `SIDEDOOR_URL`、なければ `http://localhost:8080` |
| `--basic-auth USER:PASS` | Basic 認証(Web コンソールやリバースプロキシを経由するとき) |
| `--header "NAME: VALUE"` | 追加のヘッダ。複数指定できる。`:` がなければ引数エラー |
| `--format text\|json` | 出力形式。既定は `text` |
| `--help`、`--version` | |

- 共通オプションはどの位置のコマンドの後ろにも書ける。`--header` を複数の位置に書いたときは、すべて送る。
- 共有キーとヘッダの値は ASCII の印字可能文字だけを認め、それ以外は引数エラーにする(送信時に別の文字へ化けて、原因の分からない 401 になるため)。エラーの表示にヘッダの値を含めない。
- 共有キーは、コマンドラインに残らないよう環境変数 `SIDEDOOR_API_KEY` だけで受け取る。空白のみは引数エラーとする。
- すべての DIR が存在するか先に確認し、1つでも違えば API を呼ばずに引数エラーとする。
- 1件の失敗で止めず、全件を処理する。HTTP のエラー、接続エラー、読込みエラー、`outcome` が `THREW` のものを失敗とする。解除は対象が未登録でも成功とする。

| 終了コード | 状況 |
| :---: | :--- |
| 0 | すべて成功(0件を含む) |
| 1 | 失敗が1件以上 |
| 2 | 引数エラー(コマンド・DIR の未指定、存在しない DIR、不正なオプション) |

テキスト出力は、1件ごとに `OK <パス>` または `NG <パス>` に続けて、字下げした対象と結果(`text`、スクリプト、またはエラーのコードとメッセージ、例外の連鎖)を出し、最後に `total=3 ok=2 ng=1` を出す。結果は標準出力、引数エラーは標準エラーに出す。

JSON 出力は、次の1つの文書だけを標準出力に出す。

```json
{ "total": 1, "ok": 1, "ng": 0,
  "results": [ { "file": "...", "className": "...", "method": "...", "ok": true, "response": {}, "error": "..." } ] }
```

`response` は API の応答本文(あれば)、`error` は応答が得られなかったとき、または応答の本文が空か JSON でないときの説明(HTTP ステータスを含む)。`stub list`、`stub clear`、`record` の各コマンドでは、API の応答本文(エラーを含む)をそのまま出し、応答が得られなければ `{"error": "..."}` を出す。

`record` のコマンドは次のとおり。

- `ID` は、`record list` に `#12` と出る番号か、API の `id`。番号の前の `#` は、付けても付けなくてもよい(シェルではコメントの始まりになるので、付けるなら引用符で囲む)。
- `record compare` は、省いた側を対象アプリが選ぶ([選び方](api.md#比べる2つの記録の選び方))。両方を省けば、最も新しい失敗と、それに合う成功を比べる。
- 比べられれば、違いがあってもなくても、終了コードは 0 とする。比べる相手がなければ 1 とする。
- テキスト出力では、違いを終わった順に並べ、最後に候補(`candidate`)を出す。違いが多くても、端末に残るようにするためである。違いには、`record stub --difference` で選ぶための、1から始まる番号を付ける。
- `record stub` は、比べて、候補の違い(`--difference` があればその違い)を基準と同じ結果にそろえるスクリプトを得て、`DIR/<クラス名>/<メソッド>@<名前>.js` に書く。名前は応答の `name` で、なければ `<メソッド>.js` とする。登録はしない。ファイル名は、Web コンソールの保存と同じく `/methods` の `shortMethod` による。
  - 形は、応答の `forms` の先頭とする。`--always` なら、いつも返す形(`UNCONDITIONAL`)にする。
  - `--rollback` では、`rollbackPoints` の先頭のメソッドに、その `script` を書く。
  - 同じ名前のファイルがあれば、`--force` がない限り、書かずに失敗(1)とする。
  - 違いがない、`CALL` の違いを選んだ、更新を取り消す場所がないときは、理由を示して失敗(1)とする。
  - JSON 出力は `{"file": "...", "className": "...", "method": "...", "name": "...", "base": 1, "target": 2, "form": "CONDITIONAL", "warnings": []}`(`name` は、名前があるときだけ)。失敗では、API の応答本文か `{"error": "..."}` を出す。

## 5. webconsole

### 5.1 サーバ

- `/` で画面を配信し、`/sidedoor/**` を対象アプリへ中継する。
- 中継はメソッド、パス、クエリ、本文、`Content-Type`、`Accept` だけを渡す。`Authorization` や Cookie などは渡さない。応答はステータス、`Content-Type`、本文だけを返す。
- 共有キーが設定されていれば中継時に付ける。ブラウザから届いた同名のヘッダは捨てる。
- 共有キーは ASCII の印字可能文字だけを認め、それ以外は設定エラーにする。
- 応答待ちの時間切れは、応答の本文を受け取り終えるまでの全体に適用する。
- `index.html` は毎回サーバへ確認させ(`no-cache`)、名前に内容のハッシュを含む `/assets/**` は長期間キャッシュさせる。
- 中継の失敗は [api.md](api.md) のエラーと同じ形で返す。

| HTTP | `code` | 状況 |
| :---: | :--- | :--- |
| 502 | `BACKEND_UNAVAILABLE` | 対象アプリへ接続できない、応答の途中で切断された |
| 502 | `BACKEND_UNAUTHORIZED` | 対象アプリが 401 を返した。利用者の認証失敗と区別する。共有キーの誤りか、対象アプリの認証(Spring Security など)による拒否かは `message` で分かる |
| 504 | `BACKEND_TIMEOUT` | 応答待ちの時間切れ |

- `sidedoor.console.users` が1件以上あれば、全パスに Basic 認証をかける。パスワードは平文か、`{bcrypt}` などの接頭辞付きのハッシュで指定する。平文も定数時間で比較する。利用者名は大文字と小文字を区別する。
- セッションを作らない。CORS は許可しない。
- すべての応答に `X-Frame-Options: DENY`、`X-Content-Type-Options: nosniff`、`Referrer-Policy: no-referrer`、`Content-Security-Policy`(同一オリジンのみ)を付ける。

### 5.2 画面

1画面で、次の領域からなる。文言は日本語。タブを一番上に置き、その下に対象の欄とタブの中身を並べる。

| 領域 | 内容 |
| :--- | :--- |
| 対象 | 「呼出し」と「スタブ」に共通。「記録」のタブでは使わないので隠す(入力の途中の内容は残る)。クラス(Bean の一覧から補完できる入力欄。一覧にない名前も入力できる)、Bean(「自動」または候補)、メソッド(候補から選択。総称型の引数がある候補には、実際の型を添えて表示する。戻り値は `Optional<Customer>` のように、総称型の中まで表示する) |
| タブ「呼出し」 | 引数のスクリプト、「実行」、結果 |
| タブ「スタブ」 | スタブの名前(任意)、戻り値のスクリプト、「登録」、「解除」 |
| タブ「記録」 | 記録の開始・停止、記録の一覧(基準と比較先を1件ずつ選んで「比べる」。同じリクエストの成功と失敗は初めから選んである。自動で更新、再読込み、全消去)、比較の結果、1件の内容 |
| スタブ一覧 | 登録済みのスタブと、登録してから動いた回数。名前があれば、メソッドの後に `@<名前>` を付ける。同じメソッドのスタブが2つ以上あれば、動く順の番号を付ける。選ぶと対象、名前、スクリプトに反映してスタブのタブを開く。1件ごとの解除、全解除(画面内で確認)。自動で更新、再読込み |
| 履歴 | 最近の呼出し20件(ブラウザの `localStorage`)。選ぶと対象とスクリプトに反映する。消去できる |

- core と Web コンソールは同じ版で使う。404 `PATH_NOT_FOUND` では、版が合っていないことを示す。応答の形が違って描けないときは、画面の一番外側で受け止め、同じことを示す。
- `code` のない 404 は、sidedoor の API そのものがないことを表す。どのタブでも、対象アプリの URL(コンテキストパスを含む)と、core を組み込んでいるかを確かめるよう示す。
- 結果は、戻り値、例外(型・メッセージ・原因の連鎖・開閉できるスタックトレース)、エラー(コードとメッセージ)を区別して表示する。エラーのメッセージは改行を保ち、同じ内容を例外のメッセージとして繰り返さない。
- スクリプトは `<shortMethod>.js` として保存(ダウンロード)できる。名前のあるスタブは `<shortMethod>@<名前>.js` になる。
- スタブ一覧の「まとめて保存」は、登録済みのスタブを `/stub-archive` の ZIP で保存する。画面では組み立てず、ファイル名の付け方を API と CLI の規則にそろえる。ファイル名には、続けて保存しても区別できるよう日時を入れる。
- 履歴には、成否によらず「実行」した時点で残す。直前と同じ内容は重複させない。同じメソッドの呼出しを見分けられるよう、各行に引数のスクリプトを1行で添える(コメントだけの行を除き、収まらない分は省く)。失敗したときは、結果が出てから「例外」か「エラー」の印を付ける。成功と、結果を待っている間は付けない。
- 引数と戻り値のスクリプトで、行の先頭が `(`、`[`、`` ` `` で、前の文に `;` がなく、前の行の続きとして読まれるときは、エディタの下に、その行と `;` を付ける行を注意の色で示す。`proceed()` の次の行に `({ … })` と書くと `proceed()({ … })` と読まれ、構文としては正しいので登録でき、原因の分かりにくい実行時の誤りになるためである。わざと続けていることもあるので、実行と登録は止めない。判定には、エディタの JavaScript の構文解析器を使う。
- 「呼出し」では Ctrl(Cmd)+Enter でも実行できる。誤登録を避けるため「スタブ」には割り当てない。
- クラスは、入力が止まって400ミリ秒後に、対象アプリにあるかを確かめ、あれば自動で確定してメソッドの候補を出す。なければ、確定済みの対象とメソッドの選択を残したまま、見つからないことだけを控えめに示す。末尾が `.` の入力や、クラス名の形でない入力では確かめない。
- 補完の候補を選ぶ、Enter を押す、欄を離れる、のいずれかをすると、待たずに確定する。このとき、見つからなければエラーとして示す。エラーは、打ち直すと消える。
- クラス欄の入力が確定済みのクラスと違う間は、実行、登録、解除、保存を受け付けない。
- 対象を選んだだけでは、スクリプトを書き換えない。登録内容は「エディタへ読み込む」か、スタブ一覧で選んだときに反映する。
- 名前は、対象のクラスかメソッドを替えると空に戻す。前の名前のまま、別のメソッドに登録するのを防ぐためである。名前を打っている間は、止まって300ミリ秒後に登録状況を確かめる。使えない文字は、画面では調べず、登録したときに対象アプリが返すエラーを示す。
- 操作の結果と登録状況は、操作した対象(名前も含む)についてだけ表示する。スタブ一覧の再読込みでは、選択中の対象の登録状況も更新する。
- スタブ一覧は、画面が見えている間、5秒ごとに取り直す。CLI などで登録したスタブも、操作なしで現れる。別のウィンドウやタブから戻ったときは、すぐに取り直す。中身が変わっていれば、選択中の対象の登録状況も合わせる。エディタの内容は変えない。この画面で最後に確かめたか、自分で登録・解除した内容から変わっていて、エディタの内容とも違うときは、このまま登録すると上書きすることを、注意の色で示す。401 を受けたら自動の取得を止め、「再読込み」か操作が成功したら再開する。
- 候補の取得に失敗したときは、同じクラスのまま取り直せる。
- 「記録」は、初めて開いたときから API を呼ぶ。対象の欄とは独立で、対象の選択に影響されない。
- 記録中は、「記録」のタブと画面が見えている間だけ、記録の状態と一覧を2秒ごとに取り直す。別のウィンドウやタブから戻ったときは、すぐに取り直す。選択、比較の結果、開いた内容には影響しない。リクエストが続いて選びにくいときは、「自動で更新」を外して止められる。
- 比べる組は、手で選ぶまでは、対象アプリが勧めるもの(一覧の `suggested`)にする。[選び方](api.md#比べる2つの記録の選び方)は対象アプリ側だけにあり、画面では決めない。
- 手で選んだ記録は、一覧が更新されても動かさない。もう片方をまだ手で選んでいなければ、その記録に付いた `suggestedBase` か `suggestedTarget` に合わせる。なければ未選択とする。「自動で選び直す」か全消去で、自動の選択に戻る。
- 記録の番号(`#12`)は、対象アプリが起動するたびに1から始まる。`id` は起動し直しても重ならないので、前の記録の表示から操作しても、別の記録を指すことはなく、対象アプリがなくなった理由を返す。それでも番号では見間違えるので、一覧を取り直したときに、前からの記録が1件も残っていなければ、手での選択、比較の結果、記録の内容を捨て、開いていたときは理由を見える位置に示す。上限で古い記録が押し出されただけなら、読んでいる途中のことがあるので閉じない。古い順に押し出すので、最後の全消去より後の `id` で残っていないものは、押し出されたと分かる。
- 記録の一覧には、リクエストを代表する呼出し(`firstCall`)のメソッドと引数(長いものは途中まで)、スタブが結果を差し替えたか、更新が取り消されたかを示す。スタブが元の処理の結果をそのまま返しただけの呼出しは、記録の内容でだけ示す。`POST` のように、`request` だけでは見分けられないリクエストがあるため。基準の引数が比較先と違うときと、基準にスタブで差し替えた結果があるときは、「比べる」の横で知らせる。
- 記録の一覧は、件数が増えても「比べる」と結果が離れないよう、枠の中でスクロールする。
- 呼出し、比較、記録の内容の結果と、作ったスクリプトを入れたときの「登録」と説明は、画面からはみ出していれば、見える位置までスクロールする。結果のほうが画面より高いときは、結果の先頭をそろえる。
- 比較の結果は、候補(`suggested`)、比べられなかったところ(`uncompared` と `truncated`。候補がなければ、注意の色にする)、更新を取り消す場所(`rollbackPoints`)、違いの一覧(終わった順)の順に示す。記録した呼出しの外で失敗したとき(`outsideCalls`)は、その旨と更新を取り消す場所を、候補より先に示す。候補の比較先がスタブの値なら、そのことと、記録から作ったスタブでは作り直しても直らないことを知らせる。更新を取り消す場所は、候補の呼出しを囲むものを先に並べ、2つ以上あればそのことを書く。データベースの外への作用は取り消せないので、別に差し替えることも添える。基準は成功した1回目、比較先は失敗した2回目を選ぶ。
- 記録の例外のメッセージは、200文字か4行を超えたら、先頭の3行(160文字まで)だけを示し、「全文を表示」で残りも出す。SQL を含む長いメッセージで、スタブを用意するボタンが画面の外へ押し出されるのを防ぐ。引数と戻り値は、違いのある場所を隠さないよう、省略しない。記録の内容の先頭に出す、リクエスト全体の例外も、原因を調べる入口なので省略しない。
- 「スタブを用意」は、対象にそのクラスとメソッド(両側があれば比較先、なければ基準)を選んでスタブのタブを開く。スクリプトは書き換えない。「取消しのスタブを用意」は、同じく対象を選び、戻り値のスクリプトを、比べた結果に付いた `script`(§3.7 の書き方)に置き換える。トランザクションがメソッドの中で始まる場所(`transactionInside`)では、説明も変える。
- 「基準と同じ結果のスタブを用意」(比較の結果)と「同じ結果のスタブを用意」(記録の内容の各呼出し)は、`/record-script` で作ったスクリプトと、その `name` を入れてスタブのタブを開く。比較の結果からは、比べた相手の呼出しも渡す。形は、応答の `forms` の順に並べ、先頭を初めから選ぶ。2つ以上あれば、名前かエディタを直すまでの間、ラジオボタンで選べる。形を選び直すと、名前もその形のものに替わる。選んだ形の説明と、応答の `warnings` を示す。`warnings` があれば、注意の色にする。どの形を勧めるかと、何を注意するかは、対象アプリだけが決める。注意(`notes`)があれば、先頭のコメントを確かめるよう警告の色で示す。片方だけの呼出し(`CALL`)には、そろえる相手がないので出さない。待っている間に、比べ直す、別の記録を開く、別のタブへ移るなどしたときは、応答を捨てる。
- 「取消しのスタブを用意」は、更新だけを取り消すスクリプトを入れてスタブのタブを開く。データベースの外への作用は取り消せないことを、「登録」の下にも注意の色で示す。
- どのボタンでも登録はしない。内容を確かめて「登録」を押す。
- 配色は OS の設定(ライト・ダーク)に従う。キーボードだけで操作できる。
- 通信中は二重に送信できない。古い要求の応答で新しい入力を上書きしない。

## 6. demo

組込みの参照実装。1つのメソッドを試すための `SampleService` と、呼出しの階層を持つ注文のシナリオからなる。

### 6.1 SampleService

- `SampleService`(Bean 名 `sampleService`)、それを公開する `SampleController`、`StubAspect`、起動時のスタブ一括登録からなる。

| メソッド | 振る舞い |
| :--- | :--- |
| `void toBeInvoked0()` | 何もしない |
| `long toBeInvoked1(long a, long b)` | `a + b` |
| `Long toBeInvoked2(Long a, Long b)` | どちらかが null なら null、それ以外は `a + b` |
| `LocalDateTime toBeInvoked3(LocalDate dt, LocalTime tm)` | 日付と時刻の結合 |
| `Dto1 toBeInvoked4(Dto1 a, Dto1 b)` | 各項目を `toBeInvoked2` の規則で加算 |
| `Dto2 toBeInvoked5(Dto2 a, Dto2 b)` | 各項目を `toBeInvoked4` の規則で加算 |
| `long toBeInvoked6(long a, long b)` / `int toBeInvoked6(int a, int b)` | `a - b` / `b - a` |
| `void toBeInvoked7(String message)` | `IllegalStateException(message)` を投げる(原因付き) |
| `Integer toBeStubbed1(Integer p1, Integer p2)` / `BigDecimal toBeStubbed1(BigDecimal p1, BigDecimal p2)` | `p1 + p2` |
| `LocalDateTime toBeStubbed2(LocalDate p1, LocalTime p2)` | 日付と時刻の結合 |

`Dto1(Long val1, Long val2)`、`Dto2(Dto1 val1, Dto1 val2)` は `SampleService` にネストした record。

| パス | 呼び出すメソッド |
| :--- | :--- |
| `GET /api/sample/stubbed1/int?p1=&p2=` | `toBeStubbed1(Integer,Integer)` |
| `GET /api/sample/stubbed1/decimal?p1=&p2=` | `toBeStubbed1(BigDecimal,BigDecimal)` |
| `GET /api/sample/stubbed2?p1=&p2=` | `toBeStubbed2(LocalDate,LocalTime)`(ISO 形式) |

### 6.2 注文のシナリオ

呼出しの階層のどこにスタブを当てるかを試すための例。`cherry.sidedoor.demo.shop` に置く。データは組込みの H2 に持ち、起動するたびに初期の状態へ戻る。

| パス | 呼び出すメソッド |
| :--- | :--- |
| `POST /api/orders`(`orderNo`、`customerId`、`productCode`、`quantity`) | `OrderService.place` |
| `GET /api/orders/{orderNo}` | `OrderService.find` |
| `POST /api/orders/{orderNo}/cancellation` | `CancellationService.cancel` |
| `POST /api/shipments`(`orderNo`) | `ShipmentService.ship` |
| `GET /api/stocks/{productCode}` | `StockService.find` |
| `POST /api/reviews`(`customerId`、`productCode`、`rating`) | `ReviewService.post` |
| `GET /api/shop`(顧客、操作する人、在庫、注文、評価の一覧)、`POST /api/shop/reset`(初期の状態に戻す) | 横取り点を通らない(記録に残さず、スタブの影響も受けない) |

```text
OrderService.place(トランザクション)
├─ CustomerService.require ── CustomerRepository.findById
├─ StockService.reserve ───── StockRepository.findByProductCode、decrease
├─ PaymentService.pay ─────── PaymentGateway.charge(外部サービスの代わり)
├─ OrderRepository.insert
└─ NotificationService.notify ── MailClient.send(外部サービスの代わり)

ShipmentService.ship(トランザクション)
├─ OrderRepository.findByOrderNo
├─ CustomerService.require ── CustomerRepository.findById
├─ CarrierClient.book(外部サービスの代わり)
├─ OrderRepository.markShipped
└─ NotificationService.notify ── MailClient.send

CancellationService.cancel
├─(TransactionTemplate)
│   ├─ OrderRepository.findByOrderNo
│   ├─ StockRepository.increase
│   └─ OrderRepository.markCancelled
├─ PaymentGateway.refund(外部サービスの代わり)
├─ CustomerService.require ── CustomerRepository.findById
└─ NotificationService.notify ── MailClient.send

ReviewService.post(トランザクション)
├─ CustomerService.require ── CustomerRepository.findById
├─ StockService.find ──────── StockRepository.findByProductCode
└─ ReviewRepository.insert
```

- 横取り点は、`shop` の `service`、`repository`、`external` の各パッケージとする。
- 注文と出荷のパスでは、要求ヘッダ `X-Staff-Id` があれば、コントローラの前のインターセプタが `StaffService.require`(`StaffRepository.findById`)で操作する人を確かめる。いなければ 401 を返す。ヘッダがなければ、確かめない。ログインのあるアプリのように、どのリクエストでも同じ呼出しが先に動く例であり、画面からはいつもヘッダを付ける。
- 初期データは、顧客 `C001`・`C002`、操作する人 `S001`・`S002`、商品 `P001`(在庫1)・`P002`(在庫100)。
- 同じ注文を2回送ると、原因が1つずつ現れる。先に見つかったものをスタブで解消すると、次の原因で失敗する。

| 順 | 失敗する場所 | 例外 | 1回目との違い |
| ---: | :--- | :--- | :--- |
| 1 | `StockRepository.decrease`(`P001` のとき) | `OutOfStockException`(投げるのは `StockService.reserve`) | 更新した件数が 1 と 0 |
| 2 | `PaymentGateway.charge` | `DuplicatePaymentException` | 例外 |
| 3 | `OrderRepository.insert` | `DuplicateKeyException` | 例外 |

- 同じ出荷を2回送ると、`ShipmentService.ship` が `AlreadyShippedException` を投げる。原因は、末端の `OrderRepository.findByOrderNo` が返す注文の状態の違いで、候補にはこちらが挙がる(例外を投げたメソッドが候補になるとは限らない例)。解消すると、次は `CarrierClient.book` が `AlreadyBookedException` で失敗する。
- 注文の取消しは、`@Transactional` を使わず、更新の部分だけを `TransactionTemplate` でトランザクションにする例。返金と通知は、確定した後に行う。同じ取消しを2回送ると、`AlreadyCancelledException` になる。候補は出荷と同じく `OrderRepository.findByOrderNo`、更新を取り消す場所は `CancellationService.cancel` になる。取消し済みの注文は出荷できない。
- 商品の評価は、失敗を例外にせず、結果の型(sealed の `ReviewResult`)で返す例。同じ顧客が同じ商品を2回評価すると、`ReviewRepository.insert` が `AlreadyPosted` を返し、コントローラが 409 にする。候補は `ReviewRepository.insert` になり、記録から作るスクリプトは `make` で `Posted` を作る。
- 注文と出荷の要求は、業務の処理に渡す前に確かめる。注文番号(1〜40文字)、顧客、商品は必須、数量は1以上とし、外れていれば 400 と理由を返す。
- 業務上の失敗は、未検出を 404、それ以外を 409 とし、本文は `ProblemDetail` とする。注文番号の重複では、SQL を含む元のメッセージを応答に出さない。
- 外部サービスの代わりは、受け付けた番号をメモリに持つ。トランザクションを取り消しても戻らない。番号は横取り点の外のクラスに持ち、初期の状態に戻すときに消す。
- `http://localhost:8080/` に、注文、出荷、注文の取消し、商品の評価を送る画面を置く。Web コンソールと並べて使う。
  - 記録を始めてから原因を解消するまでの手順を、画面の先頭に示す。初めは開いておき、畳める。
  - 注文は、送ったあとも入力を残し、同じ注文をそのまま送り直せる。新しい注文番号は、ボタンで作る。画面を開いている間に送った番号は、初期の状態に戻した後も使い回さない(前の番号に当てたスタブが残っていて、効いてしまうため)。
  - 送った要求と結果(ステータスと文言)を、新しい順に並べる。理由のない 500 番台では、アプリの中のエラーであることと、原因の確かめ方(Web コンソールの記録、アプリのログ)を示す。在庫と注文の一覧は、送るたびに取り直す。成功したのに、注文が一覧にないか、出荷済みや取消し済みになっていなければ、スタブで差し替えたか更新を取り消した可能性があることを、結果に添える。
  - 初期の状態に戻しても、sidedoor のスタブと記録は消えない。画面にそのことを書く。
- スタブの例は `demo/shop-stubs` に、当てる場所ごとに分けて置く。

| ディレクトリ | 当てる場所 | 同じ注文を何度送っても |
| :--- | :--- | :--- |
| `leaf` | 末端(`StockRepository.decrease`、`PaymentGateway.charge`、`OrderRepository.insert`、`ReviewRepository.insert`) | 成功する(評価も)。サービスのコードはすべて通る。まず元の処理を動かし、在庫不足・二重決済・重複のときだけ成功とみなすので、初めての注文は本当に登録される |
| `service` | 途中のサービス(`StockService.reserve`、`PaymentService.pay`)と `OrderRepository.insert` | 成功する。差し替えたサービスの中は通らず、在庫は減らず、決済もしない。商品は本物を調べ、注文は、重複のときだけ成功とみなす |
| `rollback` | `OrderService.place` と `CancellationService.cancel`(元の処理を動かし、更新だけを取り消す)、`PaymentGateway.charge`・`refund`、`MailClient.send` | 初めての注文と、受付済みの注文の取消しなら成功する。データベースは変わらない。決済とメールはデータベースの外にあって取り消せないので、元の処理を動かさずに差し替える。スタブを外せば、同じ注文番号で本当に注文できる |

### 6.3 起動時の登録とサンプル

- `demo.stub-loader.enabled`(既定 `false`)が `true` なら、起動時に `demo.stub-loader.directory`(既定 `stub-samples`)から登録する。
- サンプルは `demo/invoke-samples` と `demo/stub-samples` に置く。`invoke-samples` は全件が成功する内容とする。
