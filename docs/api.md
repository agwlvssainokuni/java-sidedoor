# HTTP API

ライブラリが対象アプリに追加する API。ベースパスは `/sidedoor/v1`(対象アプリのコンテキストパスの下)。

## 1. 共通事項

- 要求・応答の本文は JSON(UTF-8)。対象アプリの JSON 設定・例外処理の影響を受けない。
- 本文を持つ要求(POST、PUT)は `Content-Type: application/json` を必須とする(それ以外は 415)。
- 本文の未知の項目は無視する。null の項目は省略と同じに扱う。
- 応答で値がない項目は出力しない(`value` を除く。§3)。
- 共有キーが設定されているときは、すべての要求に `X-Sidedoor-Api-Key` ヘッダ(名前は設定で変更可)が要る。

### メソッドの指定

`method` は次のいずれか。空白は無視する。

| 表記 | 意味 |
| :--- | :--- |
| `name` | 同名のメソッドが1つのときだけ使える |
| `name()` | 引数なしのメソッド |
| `name(T1,T2)` | 引数型の並び。各型は完全修飾名(`java.lang.Integer`、`int`、`java.lang.String[]`)でも単純名(`Integer`、`String[]`)でもよい。ネストした型は `a.b.Outer$Inner`、`a.b.Outer.Inner`、`Inner` のいずれでもよい。型引数は書かない |

- 候補は、指定したクラスで宣言したメソッドと、継承した private 以外のメソッド(`Object` のものを除く)。オーバーライドされたもの、コンパイラが生成したもの(bridge、synthetic)は除く。
  - 別のパッケージの親が、公開していないメソッドを同じ名前と引数型で持つときは、Java のコードから見えるほうだけを候補にする。親のメソッドは、親のクラスを指定すれば呼び出せる(プロキシで横取りできないので、スタブは効かない)。
- 該当なしは `METHOD_NOT_FOUND`、複数該当は `METHOD_AMBIGUOUS`(`candidates` に候補を返す)。
- 総称型の引数は、消去した型でも、指定したクラスで型変数を解決した実際の型でも指定できる。例えば `ProductRepository extends JpaRepository<Product, Long>` では、`findById(Object)` でも `findById(Long)` でもよく、`save(Object)` でも `save(Product)` でもよい。
  - まず消去した型で照合し、1つも一致しないときだけ実際の型で照合する。1つの指定の中で両者を混ぜること(`f(T,T)` に対する `f(Object,Long)`)はできない。
  - 型変数は指定したクラスだけで解決し、Bean の実際のクラスは使わない。例えば `CrudRepository` を指定した `findById(Long)` は `METHOD_NOT_FOUND` となる。
  - 応答の `method` と、`/methods` の `method`・`shortMethod` は、どちらで指定しても消去した型で表す(`findById(java.lang.Object)`)。実際の型は `/methods` の `actualMethod`([§5](#5-入力支援))で添える。スタブもこの表記で区別するので、`findById(Long)` で登録したものを `findById(Object)` で取得・解除できる。
- 応答の `method` は、引数型を `Class#getTypeName` で表した**正規の表記**(例 `toBeInvoked6(int,int)`、`find(java.lang.String[])`)とする。

### エラー

4xx・5xx の本文は次の形とする。

```json
{
  "code": "METHOD_AMBIGUOUS",
  "message": "人が読める説明",
  "candidates": ["toBeInvoked6(int,int)", "toBeInvoked6(long,long)"],
  "exception": { "type": "...", "message": "...", "stackTrace": ["..."], "cause": {} }
}
```

`candidates` は `*_AMBIGUOUS` のとき、`exception` は原因の例外があるときだけ付く。

| HTTP | `code` | 状況 |
| :---: | :--- | :--- |
| 400 | `INVALID_REQUEST` | JSON の不正、必須項目の欠落・空白、メソッド指定の書式誤り |
| 401 | `UNAUTHORIZED` | 共有キーの不一致・欠落 |
| 403 | `CROSS_ORIGIN` | ブラウザが別オリジンのページから送った要求 |
| 404 | `CLASS_NOT_FOUND` | クラスが見つからない |
| 404 | `BEAN_NOT_FOUND` | 条件に合う Bean がない |
| 404 | `METHOD_NOT_FOUND` | 該当するメソッドがない |
| 404 | `STUB_NOT_FOUND` | スタブが登録されていない |
| 404 | `RECORD_NOT_FOUND` | 記録がない。新しい記録に押し出されて消えたものなら、`message` でその理由と、記録し直す方法を示す |
| 404 | `PATH_NOT_FOUND` | 定義されていないパス |
| 405 | `HTTP_METHOD_NOT_ALLOWED` | パスに許可しない HTTP メソッド。許可するものを `Allow` ヘッダに示す |
| 409 | `BEAN_AMBIGUOUS` | 型に合う Bean が複数あり、`@Primary` などでも1つに決まらない |
| 409 | `METHOD_AMBIGUOUS` | 該当するメソッドが複数ある |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` が `application/json` でない |
| 422 | `SCRIPT_UNAVAILABLE` | 記録した呼出しの結果から、スクリプトを作れない |
| 422 | `SCRIPT_ERROR` | スクリプトの構文エラー、評価中のエラー |
| 422 | `ARGUMENT_MISMATCH` | 引数の過不足、引数型への変換の失敗 |
| 500 | `INTERNAL_ERROR` | 想定外の例外(`exception` を必ず付ける) |

共有キーと別オリジンの検証は、パスと HTTP メソッドの判定より先に行う。`code` のない 404 が返るのは、API が組み込まれていないか無効になっているとき、またはベースパスが違うときである。

### 例外の表現

| 項目 | 内容 |
| :--- | :--- |
| `type` | 例外クラスの名前 |
| `message` | メッセージ(null なら省略) |
| `stackTrace` | 各要素の文字列の配列 |
| `cause` | 原因の例外(同じ形。なければ省略)。循環した場合はそこで打ち切る |

## 2. エンドポイント一覧

| メソッド・パス | 機能 |
| :--- | :--- |
| `POST /invocations` | メソッドを呼び出す |
| `GET /stubs` | スタブの一覧 |
| `DELETE /stubs` | スタブの一括解除 |
| `GET /stub` | スタブの取得 |
| `PUT /stub` | スタブの登録・上書き |
| `DELETE /stub` | スタブの解除 |
| `GET /stub-archive` | 登録済みのスタブをまとめた ZIP |
| `GET /beans` | Bean の候補 |
| `GET /methods` | メソッドの候補 |
| `GET /recording` | 記録しているかどうか |
| `PUT /recording` | 記録を始める・止める |
| `GET /records` | 記録の一覧 |
| `DELETE /records` | 記録をすべて消す |
| `GET /record` | 記録の取得 |
| `GET /comparison` | 2つの記録の比較 |
| `GET /record-script` | 記録した呼出し1つと同じ結果になるスクリプト |
| `GET /replay` | 成功した記録を何度でも成功させる、スタブの組 |

## 3. `POST /invocations`

| 項目 | 必須 | 内容 |
| :--- | :---: | :--- |
| `className` | ○ | 対象クラスの完全修飾名 |
| `method` | ○ | メソッドの指定 |
| `beanName` | — | 省略・空文字なら型だけで Bean を解決する |
| `script` | — | 引数を作るスクリプト。省略・空白のみなら引数なし |

正常に戻った場合(200):

```json
{ "outcome": "RETURNED", "className": "a.b.Svc", "method": "add(long,long)",
  "type": "java.lang.Long", "value": 7, "text": "7" }
```

呼び出したメソッドが例外を投げた場合(200):

```json
{ "outcome": "THREW", "className": "a.b.Svc", "method": "add(long,long)",
  "exception": { "type": "java.lang.IllegalStateException", "message": "...", "stackTrace": ["..."] } }
```

| 項目 | 内容 |
| :--- | :--- |
| `type` | 戻り値の実際の型。null なら省略。非同期のメソッドでは、結果の型 |
| `value` | 戻り値の JSON 表現。`RETURNED` のときは null でも必ず出力する |
| `text` | 戻り値を整形した JSON 文字列。大きな数値などを JavaScript で読んで精度が落ちるのを避けるため、表示にはこれを使う。null・void は `"null"` |
| `serializationError` | 戻り値を JSON にできなかったときの例外。このとき `value` は null、`text` は `toString()` の結果 |

戻り値が `Future` か `CompletionStage`(`CompletableFuture` など)なら、終わるのを待ち、その値か例外を結果とする。例外は、`ExecutionException` などに包まれていれば、中のものを返す。60秒待っても終わらなければ、`java.util.concurrent.TimeoutException` を投げたものとして返す(処理は取り消さない)。戻り値のない(`void`)非同期のメソッドは、待つ手がかりがないので、呼び出せた時点で `RETURNED` になる。

## 4. スタブ

`GET /stub`、`PUT /stub`、`DELETE /stub` は、クエリの `className` と `method`(ともに必須)、`name`(任意)で対象を特定する。

1つのメソッドに、`name` で区別して複数のスタブを登録できる。`name` を省くか空文字にすると、名前のないスタブを指す。同じ名前で登録し直すと、置き換わる。動かす順は[構成と振る舞い](architecture.md#35-スタブ)に示す。`name` は100文字までで、ファイル名にも使うので、`\ / : * ? " < > |`、制御文字、前後の空白、終わりの `.` は `INVALID_REQUEST` になる。読めなかった文字(U+FFFD)のある名前も、違う名前が同じものになりうるので、同じエラーにする。

スタブの表現:

```json
{ "className": "a.b.Svc", "method": "add(long,long)", "script": "9999", "runs": 0, "replaced": 0, "failed": 0, "skipped": 0 }
```

名前のあるスタブには `name` が付き、なければ省略する。回数は、登録してからのもので、登録し直すと 0 に戻る。

| 項目 | 内容 |
| :--- | :--- |
| `runs` | スクリプトを動かした回数。失敗したときや、`proceed()` の結果をそのまま返したときも数える |
| `replaced` | `runs` のうち、結果を差し替えた回数。わざと例外を投げた回も含む。`proceed()` の結果(次のスタブのものを含む)をそのまま返した回は含めない。`runs` が 1 以上で、これと `failed` が 0 なら、スクリプトの条件に合う引数で呼ばれていない |
| `failed` | `runs` のうち、スクリプトが失敗した回数。書き間違い、値の返し忘れ、戻り値の型に変換できない値などで、対象アプリには実行時例外が届いている |
| `failure` | 最後に失敗した理由。失敗していなければ省略する。対象アプリのログにも WARN で出る |
| `skipped` | 同じ呼出しで、先に動くスタブが次へ進まなかったので、動かなかった回数。`runs` には含めない |
| `ineffective` | 効かない見込みの理由。登録したときに調べる。登録そのものは成功している。確実に効かないと分かるときだけ付き、1度でも動けば省略する。調べ方は[構成と振る舞い](architecture.md#35-スタブ)に示す |

`ineffective` がないことは、効くことを意味しない。呼んだはずなのに `runs` も `skipped` も 0 のままなら、対象のメソッドがアスペクトの範囲に入っていないか、プロキシを通らない呼出し(同じ Bean の中の `this.method()` など)である。

| 操作 | 要求 | 応答(200) |
| :--- | :--- | :--- |
| `GET /stub?className=&method=[&name=]` | | スタブ。未登録なら 404 `STUB_NOT_FOUND` |
| `PUT /stub?className=&method=[&name=]` | `{"script": "..."}`。空白のみは `INVALID_REQUEST`、構文エラーは `SCRIPT_ERROR` | 登録したスタブ |
| `DELETE /stub?className=&method=[&name=]` | | `{"removed": 1}`。未登録なら `{"removed": 0}` |
| `GET /stubs[?className=]` | 登録時のクラス名で絞り込める | `{"startedAt": "...", "version": "...", "stubs": [...]}`。`startedAt` は対象アプリが起動した時刻で、前の応答と違えば、それまでに登録したスタブは失われている。`version` は組み込んだ core の版で、分からなければ省略する。クラス名、メソッドの順に並び、同じメソッドのものは動かす順になる |
| `DELETE /stubs[?className=]` | 同上 | `{"removed": <件数>}` |
| `GET /stub-archive[?className=]` | 同上 | ZIP(`application/zip`)。`<クラス名>/<メソッド>.js`(名前があれば `<メソッド>@<名前>.js`)に、スクリプトをそのまま入れる。なければ、中身のない ZIP |

`/stubs` と `/stub-archive` の `className` は登録済みの名前との文字列比較で、存在しないクラスでもエラーにならない。空文字を指定した場合はどれにも一致しない(空のパラメータで全件を解除してしまう事故を防ぐ)。

`/stub-archive` のファイル名には、`/methods` の `shortMethod` と同じ表記を使う。展開すると、[スクリプトファイルの規約](architecture.md#36-スクリプトファイル)どおりの配置になる。失敗したときは、ほかの操作と同じ JSON のエラーを返す。

```bash
curl -OJ -H "X-Sidedoor-Api-Key: $SIDEDOOR_API_KEY" http://localhost:8080/sidedoor/v1/stub-archive   # sidedoor-stubs.zip
```

## 5. 入力支援

`GET /beans[?className=]`: className を指定するとその型の Bean(サブタイプを含む)、省略・空文字なら全 Bean を、Bean 名の順に返す。`className` は利用者が定義したクラス(プロキシのクラスではない)。

```json
{ "beans": [ { "beanName": "sampleService", "className": "cherry.sidedoor.demo.SampleService" } ] }
```

`GET /methods?className=[&methodName=]`: 候補を `method` の順に返す。該当なしは空の配列。

```json
{ "methods": [ { "method": "toBeInvoked2(java.lang.Long,java.lang.Long)",
                 "shortMethod": "toBeInvoked2(Long,Long)",
                 "returnType": "java.lang.Long",
                 "declaringClass": "cherry.sidedoor.demo.SampleService" } ] }
```

`shortMethod` は単純名による表記で、ファイル名と画面の表示に使う。同じクラスの候補の中で `shortMethod` が重複するときは、`shortMethod` に正規の表記を入れる。

総称型の引数があり、指定したクラスでの実際の型が消去した型と違う候補には、実際の型を単純名で表した `actualMethod` が付く(例えばリポジトリの `findById(java.lang.Object)` に `"actualMethod": "findById(Long)"`)。`List<T>` のように消去した型が変わらないものや、型変数を解決できないものには付かない。画面の表示のためのもので、まれに別々のメソッドで同じ値になりうるので、メソッドの指定には `method` を使う。

戻り値の型が、総称型の中まで見ると `returnType` より詳しく分かる候補には、実際の型を単純名で表した `actualReturnType` が付く(例えば `"returnType": "java.util.Optional"` に `"actualReturnType": "Optional<Customer>"`)。型変数は指定したクラスで解決する(リポジトリの `save` なら `Product`)。ワイルドカードは境界の型で表し、一部だけ解決できないときはそこを `?` とする。これも画面の表示のためのものである。

## 6. 呼出しの記録

対象アプリへの HTTP リクエストごとに、横取り点(アスペクト)を通ったメソッドの呼出しを記録する。`/sidedoor` への要求は記録しない。既定では記録せず、`PUT /recording` に `{"enabled": true}`(`enabled` は必須の真偽値)を送ると始まる。止めても、残っている記録は消えない。記録するかどうかはリクエストの始めに決まる。処理中のリクエストは、途中で始めても記録されず、途中で止めても消しても、終わってから残る。

`GET /recording`、`PUT /recording` の応答:

```json
{ "enabled": true, "masked": ["password", "passwd", "pwd", "passphrase", "secret"] }
```

`masked` は、値を隠す引数や項目の名前(対象アプリの設定 `sidedoor.recording.mask`)。空なら何も隠さない。隠した値は、記録のどの項目でも `***(a1b2c3)` の形になる。かっこの中が同じなら同じ値で、対象アプリを起動し直すと変わる。見分け方は [architecture.md の「秘密の値」](architecture.md#秘密の値)にある。

`GET /records`: 終わったリクエストを、新しい順に返す。新しいものから100件だけを残す。記録した呼出しが1つもないリクエストは残さない。クライアントが応答を受け取った直後には、まだ現れないことがある。

```json
{ "records": [ { "id": 179828753400013, "startedAt": "2026-12-24T10:00:05.123+09:00",
                 "request": "POST /api/customers/bob", "status": 500, "callCount": 2,
                 "firstCall": { "className": "a.b.CustomerService", "method": "register(java.lang.String)",
                                "arguments": ["\"bob\""] },
                 "suggestedBase": 179828753400012 } ],
  "suggested": { "base": 179828753400012, "target": 179828753400013 } }
```

- `id` は、対象アプリが起動した時刻に、起動してからの番号を続けたもの。下5桁が番号で、メッセージとスクリプトのコメントには、これだけを `#13` のように示す。起動し直すと番号は1に戻るが、`id` は重ならず、後の記録ほど大きい。記録を指定するところでは、番号だけ(`13`)でも指定できる。番号は、いま動いている対象アプリの記録を指すので、前に得た記録を確実に指すには `id` を使う。
- `suggested` は、[比べる](#比べる2つの記録の選び方)のに勧める2つの記録。なければ省略する。


`DELETE /records`: `{"removed": <件数>}` を返す。

`GET /record?id=`: 一覧の項目に、呼出しの一覧 `calls` を加えて返す(`suggestedBase` と `suggestedTarget` は付かない)。該当なしは `RECORD_NOT_FOUND`。

```json
{ "id": 179828753400013, "startedAt": "2026-12-24T10:00:05.123+09:00", "request": "POST /api/customers/bob",
  "status": 500, "callCount": 2,
  "firstCall": { "className": "a.b.CustomerService", "method": "register(java.lang.String)", "arguments": ["\"bob\""] },
  "calls": [
    { "index": 0, "depth": 0, "className": "a.b.CustomerService", "method": "register(java.lang.String)",
      "arguments": ["\"bob\""], "outcome": "THREW",
      "exception": { "type": "a.b.DuplicateException", "message": "..." },
      "transaction": "a.b.CustomerService.register" },
    { "index": 1, "depth": 1, "className": "a.b.CustomerRepository", "method": "findByName(java.lang.String)",
      "arguments": ["\"bob\""], "outcome": "RETURNED", "result": "Optional[Customer{id=1, name=\"bob\"}]",
      "transaction": "a.b.CustomerService.register" } ] }
```

| 項目 | 内容 |
| :--- | :--- |
| `request` | HTTP メソッドと、クエリを含むパス。コンテキストパスも含み、エンコードされたままとする |
| `status` | 応答の HTTP ステータス。例外がコンテナまで届いたときは、エラー画面が別のステータスを返しても 500 とし、記録の `exception` に型とメッセージを入れる(`ServletException` に包まれていれば、中の例外のもの) |
| `truncated` | 呼出しが多すぎて途中から記録しなかったとき `true`(それ以外は省略)。1つのリクエストで1000件まで残す |
| `firstCall` | リクエストを代表する呼出しの、クラス名、メソッド、引数の要約。`request` が同じでも本文の違うリクエストを、人が見分ける手がかりになる。コントローラから直に呼んだ処理のうち、内側の呼出しが最も多いもの(同じなら、引数のあるもの、先のもの)とする。フィルタなどが行う認証の呼出しは除く。コントローラの中の呼出しがなければ、全体の中から同じように選ぶ |
| `suggestedBase` | その記録を比較先(`target`)にするときに勧める、基準(`base`)の `id`。一覧だけに付き、なければ省略 |
| `suggestedTarget` | その記録を基準にするときに勧める、比較先の `id`。一覧だけに付き、なければ省略 |
| `calls` | 呼び出した順。`depth` は入れ子の深さ |
| `className`、`method` | そのままスタブの対象に指定できるクラス名と、正規の表記 |
| `arguments`、`result` | 値の要約。戻り値のない(`void`)メソッドと、例外を投げた呼出しでは、`result` を省略する |
| `outcome`、`exception` | `RETURNED` または `THREW` と、投げた例外の型・メッセージ |
| `transaction` | 呼出しの時点で動いていたトランザクションの名前。`@Transactional` なら、始めたメソッドの `<クラス名>.<メソッド名>`。なければ省略 |
| `transactionInside` | 呼出しが始まった時点では動いていなかったトランザクションが、その中で始まったとき `true`(それ以外は省略)。`TransactionTemplate` を使うメソッドなどに付く。直に内側の呼出しを1つも記録していなければ、分からないので付かない |
| `stubbed` | スタブのスクリプトが動いたとき `true`(それ以外は省略)。リクエストに付くときは、どれかの呼出しで動いたことを表す |
| `replaced` | スタブが結果を差し替えたか。スクリプトが `proceed()` の結果(例外を含む)をそのまま返したときは `false`。`stubbed` が付くときだけ付く。リクエストに付くときは、どれかの呼出しで差し替えたことを表す |
| `rolledBack` | トランザクションを始めたか、中で始まった(`transactionInside`)メソッドが正常に戻ったが、そのトランザクションが取消しになっていて、更新が残らないとき `true`(それ以外は省略)。例外で終わった呼出しには付かない。リクエストに付くときは、どれかの呼出しに付いたことを表す |

`GET /comparison[?base=][&target=]`: 2つの記録(`id`)の呼出しを、終わった順に突き合わせる。同じメソッドの呼出しどうしを、順を保ってできるだけ多く対応させ、同じ数なら引数の同じものを選ぶ。`base` には成功した1回目、`target` には失敗した2回目を指定することを想定する。片方を省けば、もう片方に合う記録を選ぶ。両方を省けば、一覧の `suggested` の2つを比べる。相手が見つからなければ `RECORD_NOT_FOUND`。

```json
{ "base": 179828753400012, "target": 179828753400013,
  "differences": [
    { "kind": "PRESENCE",
      "base":   { "index": 1, "className": "a.b.CustomerRepository", "result": "Optional.empty" },
      "target": { "index": 1, "className": "a.b.CustomerRepository", "result": "Optional[Customer{id=1, name=\"bob\"}]" } },
    { "kind": "VALUE",
      "base":   { "index": 2, "className": "a.b.OrderRepository", "result": "Order{no=\"A-1\", lines=List(1件)}" },
      "target": { "index": 2, "className": "a.b.OrderRepository", "result": "Order{no=\"A-1\", lines=List(1件)}" },
      "places": [ { "path": "lines[0].stock", "base": "5", "target": "0" } ] } ],
  "suggested": 0,
  "rollbackPoints": [ { "className": "a.b.CustomerService", "method": "register(java.lang.String)",
                        "script": "const tx = …", "warnings": ["…"] } ] }
```

| 項目 | 内容 |
| :--- | :--- |
| `argumentsDiffer` | 引数の値の違うリクエストどうしのとき `true`(それ以外は省略)。毎回変わりそうな値(日時など)の違いは数えない |
| `differences` | 結果の違い。終わった順。`base`・`target` は `calls` の要素と同じ形(上の例では一部を略した) |
| `places` | `differences` の要素の中で、戻り値の違う場所。`path` は場所(`customer.address.city`、`[11].stock`、`["key"]`。集合の要素は、位置に意味がないので `[]`)、`base` と `target` はそこの値を短い文字列にしたもの。戻り値そのものが違うときは、`path` を空にし、要約を見比べれば分かるときは含めない。片方にしかなければ、ない側を省略する。10件までとし、残りの数を `morePlaces` に示す。分からなければ省略 |
| `suggested` | スタブの候補として最も見込みのある違いの、`differences` での位置。最初の `EXCEPTION` か `PRESENCE` か `TYPE`、なければ最初の `VALUE`、それもなければ `CALL`。ただし、呼び出した処理の内側に違いがあり、そのために例外で終わったか別の道をたどった呼出し(読み込んだ状態を見て例外を投げたサービスなど)は、内側の違いの結果とみて、`CALL` のすぐ前まで下げる。コントローラに入る前の呼出し(認証で利用者を読むなど)と、スタブが結果を差し替えた呼出しの内側は、ほかに違いがないときだけ選ぶ。同じ順位の中では、`target` がスタブの値を返したもの(`replaced` が `true` で、例外でない)と、毎回変わりそうな値(日時、UUID、乱数のような長い文字列)だけが違うものを後にする。違いがなければ省略 |
| `outsideCalls` | ステータスは違うのに、`EXCEPTION`・`PRESENCE`・`TYPE` の違いも、途中で終わった呼出しもないとき `true`(それ以外は省略)。その後も同じ処理が続く、余分なだけの `CALL` は数えない。トランザクションの確定時など、記録した呼出しの外で失敗した可能性がある。`uncompared` か `truncated` があれば、見落としているかもしれないので付けない |
| `uncompared` | 違いは見つからなかったが、戻り値の中身に、比べられない部分のある呼出し。`base` の呼出しの `index`、`className`、`method` と、比べられない部分の場所と理由(`reason`。`lines: UnmodifiableRandomAccessList` など)を示す。10件までとし、なければ省略する。エンティティの項目にある遅延読込みのコレクションとプロキシ、コントローラに入る前の呼出しは、いつも並んでしまうので数えない |
| `truncated` | どちらかの記録が、呼出しが多すぎて途中で終わっているとき `true`(それ以外は省略)。その先の違いは分からない |
| `rollbackPoints` | `base` の中で、トランザクションを始めたか、中で始まったメソッド。更新を取り消すスタブを登録する場所になる。候補の呼出しを囲むものを先に並べる。読み取り専用のトランザクションと、コントローラに入る前の処理は除く。記録した呼出しの中になければ空。`script` は、そこにそのまま登録できる、更新だけを取り消すスクリプト。スタブが動く時点でトランザクションが始まっているかによって、[書き方](architecture.md#更新を取り消して同じリクエストを何度でも実行する)が違う。`warnings` は、登録する前に利用者に知らせること |

| `kind` | 違い |
| :--- | :--- |
| `EXCEPTION` | 片方だけが例外を投げた、または例外の型が違う |
| `PRESENCE` | 戻り値が null・空・0・false かどうかが違う |
| `TYPE` | 戻り値のクラスが違う(アプリのクラスのオブジェクトのとき。`Optional` なら中のもの)。失敗を例外にせず、結果の型で返すときなど |
| `VALUE` | 戻り値の内容が違う(採番や時刻のように、原因ではない違いも含む)。要約(`result`)が同じでも、内側の値が違えば含める |
| `CALL` | 片方だけで呼び出した。初回だけの読込みや、失敗して行わなかった処理など。続けて行ったものを1つにまとめ、`base` と `target` にはそれぞれの最初のもの、`baseOnly` と `targetOnly` には数を示す(なければ省略)。その後の呼出しも比べる |

#### 比べる2つの記録の選び方

同じリクエスト(`request` が同じ)の、成功したものを基準、失敗したものを比較先にする。ステータスが400以上を失敗とする。

- 比較先に合う基準は、それより前の成功から選ぶ。引数の値の違いが少ないもの、スタブで結果を差し替えていないもの、新しいものの順に優先する。
- 基準に合う比較先は、失敗から選ぶ。引数の値の違いが少ないもの、新しいものの順に優先する。基準より前のものでもよい。
- どちらも決めていなければ、基準の見つかる失敗のうち、最も新しいものを比較先にする。
- 引数の値は、コントローラから直に呼んだ処理のものを、どちらの記録にもある場所だけで比べる。毎回変わりそうな値(日時、オブジェクトの中の UUID や乱数のような文字列)と、中身の一部しか分からない値(コレクションなど)は、ほかの値の違いが同じ数のときだけ見る。

`GET /record-script?id=&call=[&target=&targetCall=]`: 記録(`id`)の中の呼出し(`calls` の `index`)と同じ結果になる、スタブのスクリプトを作る。登録はしない。対象アプリのクラスのオブジェクトを試しに組み立てて、記録と同じになるかを確かめる。

できるだけ、記録と同じ引数のときだけその結果を返し、ほかの引数では次のスタブか元の処理へ進む形にする。引数がオブジェクトなら、その中の値で見分ける。`target` と `targetCall` には、比べた相手の記録と、その中の対応する呼出しを指定する。2つの呼出しで値の違う引数や、オブジェクトの中の値(日時など)は、次の呼出しでも変わると考えられるので、条件に含めない。指定するなら両方とし、同じメソッドの呼出しでなければ `INVALID_REQUEST`。

```json
{ "className": "a.b.CustomerRepository", "method": "findByName(java.lang.String)",
  "forms": [
    { "form": "CONDITIONAL", "name": "bob",
      "script": "// 記録 #12 の findByName(String) と同じ結果にする\n// 注意: orders は含めていません(PersistentBag)\nconst recorded = () => {\n  if (arg0 === \"bob\") return {id: 1, name: \"bob\"}\n  return proceed()  // 記録にない引数では、次のスタブか元の処理へ進む\n}\nrecorded()",
      "notes": [ "orders は含めていません(PersistentBag)" ], "warnings": [] },
    { "form": "UNCONDITIONAL",
      "script": "// 記録 #12 の findByName(String) と同じ結果にする\n// 注意: orders は含めていません(PersistentBag)\n({id: 1, name: \"bob\"})",
      "notes": [ "orders は含めていません(PersistentBag)" ],
      "warnings": [ "引数によらず、いつもこの結果を返すので、ほかの処理でも、元の処理を行わなくなります" ] } ] }
```

| 項目 | 内容 |
| :--- | :--- |
| `className`、`method` | スタブを登録する対象。呼出しの `className`、`method` と同じ |
| `forms` | 選べる形。勧める順に並べ、先頭を勧める。1つ以上ある |
| `name` | 勧めるスタブの名前。条件に使う引数の値をつなげたもので、同じ引数の分を作り直せば同じ名前になる。1つのリクエストの中で、違う引数で何度も呼ばれていれば、すべての組を `;` でつなげる。40文字を超えたり、名前に使えない文字があったりすれば、直したうえで、区別のための印を付ける。`UNCONDITIONAL` では、ほかのスタブを隠さないよう、名前なしを勧めるので、省略する |
| `script` | そのまま登録できるスクリプト。`notes` と同じ内容を、先頭のコメントに含む |
| `notes` | 記録と同じにならない点と、そのままでは使えない理由。空なら、同じ結果になることを確かめてある。元の処理が、引数のオブジェクトの項目を書き換えるとき(採番した ID を入れるなど)も、書き換えないことをここに示す |
| `warnings` | その形を登録する前に、知らせること。ほかの処理にも効く、その名前で登録済みの、中身の違うスタブと置き換わる、比べた相手の内容が違うために見分けに要る引数が条件から外れている、注文番号のようにリクエストを見分ける値が引数にないので、引数の同じ呼出しならほかのリクエストにも効く、のうち当てはまるもの |

| `form` | 形 |
| :--- | :--- |
| `CONDITIONAL` | 記録と同じ引数のときだけ結果を返し、ほかの引数では `proceed()` で次のスタブか元の処理へ進む。条件にできる引数がないとき(引数がないときも)と、結果がすべて同じで引数の組が50を超えるときは、ない |
| `UNCONDITIONAL` | 引数によらず、いつも結果を返す。必ずある |

比べるのは、戻り値か、投げた例外(型、メッセージ、原因の型、独自の項目)である。引数のオブジェクトの書換えは、再現せず、`notes` に示す。並びの中や、入れ子の内側のオブジェクトの書換えは、分からないので示さない。

記録か呼出しがなければ `RECORD_NOT_FOUND`、結果の写しがなければ(大きすぎる、秘密の値として隠した、`InputStream` のように組み立てられないなど)理由とともに `SCRIPT_UNAVAILABLE`。

`GET /replay?base=[&target=]`: 成功した記録(`base`)から、同じリクエストを何度でも成功させる、スタブの組を作る。登録はしない。失敗の原因が複数あっても、失敗した所より先で何が起きるかは、成功した記録に残っているので、まとめて作れる。

差し替えるのは、内側の呼出しを記録していない、末端の呼出しだけである。リポジトリや外部サービスのクライアントを差し替え、それを使う処理は、本来のコードを動かす。コントローラに入る前の呼出しは除く。

```json
{ "stubs": [
    { "call": 6, "className": "a.b.PaymentGateway", "method": "charge(java.lang.String,java.math.BigDecimal)",
      "difference": "EXCEPTION", "recommended": true, "name": "A-1,800.00", "form": "CONDITIONAL",
      "script": "// 記録 #1 の charge(String,BigDecimal) と同じ結果にする\n…", "notes": [], "warnings": [] } ],
  "unavailable": [
    { "call": 9, "className": "a.b.Files", "method": "open(java.lang.String)",
      "reason": "この呼出しの結果からは、スクリプトを作れません: …" } ] }
```

| 項目 | 内容 |
| :--- | :--- |
| `stubs` | 末端の呼出しを、メソッドごとに1つにまとめたもの。呼び出した順。`name`、`form`、`script`、`notes`、`warnings` は、`/record-script` の勧める形と同じ |
| `unavailable` | スクリプトを作れなかった呼出しと、その理由(`reason`)。`target` があれば、違いのある呼出しだけを示す |
| `call` | 元にした呼出しの、`base` の `calls` での `index` |
| `difference` | `target` との違い(`kind`)。`CALL` は、`target` では行われなかったことを表す。違いがないか、`target` がなければ省略 |
| `recommended` | 登録を勧めるか |

`target`(失敗した記録)があれば、結果が違った呼出しと、`target` では行われなかった呼出しを勧める。次のものは勧めない。

- 毎回変わりそうな値(日時など)だけの違い。
- `EXCEPTION`・`PRESENCE`・`TYPE` の違いより手前にある `VALUE` の違い。値が違っても、処理は先へ進んでいるので、原因ではない。差し替えると、ほかのリクエストに、記録したときの値(在庫の数など)を見せ続けることになる。
- 引数で見分けられず、いつも返す形(`UNCONDITIONAL`)になるもの。採番なら、ほかのリクエストにも同じ番号を返してしまう。`EXCEPTION`・`PRESENCE`・`TYPE` の違いのときだけ勧める。

`target` がなければ、`CONDITIONAL` になるものをすべて勧める。失敗を待たずに用意できるが、参照の結果も記録したときの値に固定する。
