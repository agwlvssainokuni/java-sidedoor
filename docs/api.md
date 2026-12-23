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
| 409 | `BEAN_AMBIGUOUS` | 型に合う Bean が複数あり、`@Primary` などでも1つに決まらない |
| 409 | `METHOD_AMBIGUOUS` | 該当するメソッドが複数ある |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | `Content-Type` が `application/json` でない |
| 422 | `SCRIPT_ERROR` | スクリプトの構文エラー、評価中のエラー |
| 422 | `ARGUMENT_MISMATCH` | 引数の過不足、引数型への変換の失敗 |
| 500 | `INTERNAL_ERROR` | 想定外の例外(`exception` を必ず付ける) |

未定義のパスと許可しない HTTP メソッドは、対象アプリの標準の応答(404・405。Spring Security を使うアプリでは 401 など)になり、`code` は付かない。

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
| `GET /beans` | Bean の候補 |
| `GET /methods` | メソッドの候補 |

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
| `type` | 戻り値の実際の型。null なら省略 |
| `value` | 戻り値の JSON 表現。`RETURNED` のときは null でも必ず出力する |
| `text` | 戻り値を整形した JSON 文字列。大きな数値などを JavaScript で読んで精度が落ちるのを避けるため、表示にはこれを使う。null・void は `"null"` |
| `serializationError` | 戻り値を JSON にできなかったときの例外。このとき `value` は null、`text` は `toString()` の結果 |

## 4. スタブ

`GET /stub`、`PUT /stub`、`DELETE /stub` は、クエリの `className` と `method`(ともに必須)で対象を特定する。

スタブの表現:

```json
{ "className": "a.b.Svc", "method": "add(long,long)", "script": "9999" }
```

| 操作 | 要求 | 応答(200) |
| :--- | :--- | :--- |
| `GET /stub?className=&method=` | | スタブ。未登録なら 404 `STUB_NOT_FOUND` |
| `PUT /stub?className=&method=` | `{"script": "..."}`。空白のみは `INVALID_REQUEST`、構文エラーは `SCRIPT_ERROR` | 登録したスタブ |
| `DELETE /stub?className=&method=` | | `{"removed": 1}`。未登録なら `{"removed": 0}` |
| `GET /stubs[?className=]` | 登録時のクラス名で絞り込める | `{"stubs": [...]}`。クラス名、メソッドの順に並ぶ |
| `DELETE /stubs[?className=]` | 同上 | `{"removed": <件数>}` |

`/stubs` の `className` は登録済みの名前との文字列比較で、存在しないクラスでもエラーにならない。空文字を指定した場合はどれにも一致しない(空のパラメータで全件を解除してしまう事故を防ぐ)。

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
                 "declaringClass": "cherry.sidedoor.demo.SampleService" },
               { "method": "findById(java.lang.Object)",
                 "shortMethod": "findById(Object)",
                 "returnType": "java.util.Optional",
                 "declaringClass": "org.springframework.data.repository.CrudRepository",
                 "actualMethod": "findById(Long)" } ] }
```

`shortMethod` は単純名による表記で、ファイル名と画面の表示に使う。同じクラスの候補の中で `shortMethod` が重複するときは、`shortMethod` に正規の表記を入れる。

`actualMethod` は、指定したクラスで型変数を解決した引数型を単純名で表したもので、画面の表示のために添える。解決した引数型が消去した型と違うときだけ付き、同じとき(総称型でない、`List<T>` のように消去後の型が同じ、型変数を解決できない)は項目ごと出力しない。まれに別々のメソッドで同じ値になりうるので、メソッドを確実に指定するには `method` を使う。
