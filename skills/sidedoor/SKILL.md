---
name: sidedoor
description: 稼働中の Spring Boot アプリの内部を、java-sidedoor で調べて操作する。Bean のメソッドを直接呼ぶ、メソッドの戻り値や例外を差し替える(スタブ)、2つのリクエストの内部の呼出しを記録して比べる、の3つを、再ビルドも再起動もせずに行う。java-sidedoor(sidedoor、SIDEDOOR_URL、/sidedoor/v1)を組み込んだアプリで、「1回目は成功するのに2回目は失敗する」「同じリクエストを何度でも成功させたい」「異常系や境界条件を再現したい」「外部サービスや決済を呼ばずに試したい」「このサービスのメソッドだけ動かして結果を見たい」「どのメソッドが原因か知りたい」といった依頼を受けたら、ソースを書き換えたりログを足したりする前に、必ずこの Skill を使う。
---

# sidedoor で、動いているアプリの中を調べて操作する

対象アプリに組み込まれた HTTP API を、CLI(`sidedoor`)か `curl` で使う。ソースを読んで立てた仮説を、動いているアプリで確かめるための道具である。

## 始める前に

**相手を確かめる。** 呼出しとスタブは、対象アプリの中で任意のコードを動かす。利用者が示した開発用のアプリだけを相手にし、手元のマシンの外にあるアプリや、ほかの人と共有しているアプリでは、更新を伴う呼出しやスタブの登録の前に、利用者に確認する。

**接続を確かめる。** 接続先と共有キーは、環境変数で渡す。キーの値は、出力や報告に書かない。

```bash
export SIDEDOOR_URL=http://localhost:8080    # 対象アプリの URL(コンテキストパスを含む)
export SIDEDOOR_API_KEY=…                    # 対象アプリと同じ値。設定していなければ不要
sidedoor stub list                           # なければ java -jar java-sidedoor-cli.jar stub list
```

ここで一覧に出たスタブは、ほかの人か前の作業のものである。内容を控えておき、断りなく外さない。`stub clear` と `stub put --replace` は、それも外してしまう。

**何をするかで選ぶ。**

| したいこと | 進み方 |
| :--- | :--- |
| 同じリクエストの成功と失敗の違いを調べる。何度でも成功させる | [記録して比べる](#記録して比べる) |
| メソッドを1つ動かして、結果を見る | [メソッドを呼ぶ](#メソッドを呼ぶ) |
| 戻り値や例外を、条件を決めて差し替える | [スタブを書く](#スタブを書く) |
| 本物の処理を最後まで動かし、データベースには残さない | [更新だけを取り消す](#更新だけを取り消す) |

## 記録して比べる

原因の候補も、直すスタブも、対象アプリが記録から作る。自分でスクリプトを書くより先に、これを試す。

```bash
sidedoor record start
# 対象アプリに、同じリクエストを2回送る(1回目は成功、2回目は失敗)
sidedoor record compare            # 違いと、候補(candidate)を示す
sidedoor record stub stubs         # 直すスタブを、ファイルに作る。まだ登録しない
sidedoor stub put stubs            # 登録する
# もう一度同じリクエストを送り、成功することを確かめる
sidedoor record stop
```

- **1回目の成功は、本物の処理である。** 在庫などのデータを使い、決済やメールも動く。困るときは、試しても差し支えない内容で送る。
- 比べるには、成功した記録が要る。すでに失敗する状態になっているなら、番号などを変えた新しい内容で、成功と失敗を1回ずつ記録する。
- `candidate` は、最も見込みのある候補で、断定ではない。例外を投げた場所と、原因の場所は違うことがある。候補のメソッドと、その呼出し元のソースを読んで裏を取る。
- 失敗の原因は、1つとは限らない。`record stub` は、失敗した所より先で起きるはずの失敗の分も、まとめて作る。
- `warning` は、必ず読む。「ほかのリクエストにもこの結果を返します」とあれば、そのメソッドの引数では、リクエストを見分けられない。それで困るなら、見分けられる引数(注文番号など)を受け取る外側のメソッドに当てる。`record compare` の一覧に `[5]` のように出ていれば、`sidedoor record stub stubs --difference 5` で、その1件だけを作れる。使わないファイルは、登録する前に消す。
- 外側に当てるほど、本物の処理は動かなくなる。何が動かなくなるか(在庫、決済、登録、通知など)を、利用者に伝える。
- まだ失敗するときは、`record compare` からやり直す。
- 本物の処理を最後まで動かし、データベースの更新だけを取り消したいときは、`sidedoor record stub stubs --rollback` を使う。`record compare` の `rollback:` の行に出るメソッドに当てるスタブができる。1回目の成功はデータベースに残るので、それも困るなら、記録から作らずに[手で書く](#更新だけを取り消す)。
- 自動で選ばれた組が違うときは、`sidedoor record list` で番号を見て、`--base 1 --target 3` で選ぶ。`sidedoor record show 3` で、呼出しの全体を見られる。
- 呼出しが多いと、出力も長い。`--format json` を付けて `jq` で絞る。

## メソッドを呼ぶ

クラスとメソッドの名前は、ソースか、次の API で確かめる。CLI には、これに当たるコマンドがない。

```bash
api() { curl -sS -H "X-Sidedoor-Api-Key: $SIDEDOOR_API_KEY" "$@"; }
api "$SIDEDOOR_URL/sidedoor/v1/beans" | jq -r '.beans[] | "\(.className)  \(.beanName)"' | grep -i order
api -G --data-urlencode className=com.example.service.OrderService "$SIDEDOOR_URL/sidedoor/v1/methods" |
  jq -r '.methods[] | "\(.shortMethod) -> \(.actualReturnType // .returnType)"'
```

1件だけ呼ぶときは、`curl` が早い。`script` には、引数を並べた配列を JavaScript で書く。

```bash
jq -n --arg c com.example.service.StockService --arg m 'find(String)' --arg s '["P001"]' \
    '{className: $c, method: $m, script: $s}' |
  api -H 'Content-Type: application/json' -d @- "$SIDEDOOR_URL/sidedoor/v1/invocations"
```

- **メソッドは本当に動く。** 更新するメソッドを呼べば、データベースも外部サービスも変わり、元に戻らない。読むだけのメソッドから始める。
- 呼び出したメソッドが例外を投げても、HTTP は 200 になる。成否は `outcome`(`RETURNED` か `THREW`)で見る。
- 引数が `List` 1つなら、`[[1, 2, 3]]` と二重にする。
- 何件も呼ぶときや、残しておきたいときは、下のファイルの規約で置き、`sidedoor invoke DIR` を使う。中身は引数の配列。

## スタブを書く

### ファイルの置き方

`<ルート>/<完全修飾のクラス名>/<メソッド>.js`。オーバーロードがあれば、引数の型まで書く。同じメソッドに複数置くときは、`@名前` で区別する。

```text
stubs/
└── com.example.gateway.PaymentGateway/
    ├── charge(String,BigDecimal).js
    └── charge(String,BigDecimal)@A-001.js
```

名前のあるものから名前の順に、先頭の1つだけが動く。`proceed()` を呼ぶと、次のスタブか、最後は元の処理へ進む。

### スクリプト

最後の式の値が、戻り値の型へ変換される。元の引数は `arg0`、`arg1`、…。`proceed()` は、元の引数のまま元の処理を動かす(引数は渡せない)。

```javascript
// 条件に合うときだけ差し替え、ほかは元の処理に任せる
arg0.orderNo() === "A-001" ? {orderNo: "A-001", status: "SHIPPED"} : proceed()
```

```javascript
// 一部の項目だけを変える
copy(proceed(), {quantity: 5})
```

```javascript
// Optional を返すメソッドなら、map の中で変える
proceed().map(each => copy(each, {quantity: 5}))
```

```javascript
// 条件に合うときだけ、例外を起こす。戻り値のない(void)メソッドでも、同じ形でよい
if (arg0.customerId() === "C002") throw new (Java.type("java.lang.IllegalStateException"))("異常系の確認")
proceed()
```

間違えても黙って通り、「スタブが効かない」ように見えるものがある。書いたら、次を見直す。

- **引数の項目は、メソッドを呼んで読む。** record は `arg0.orderNo()`、ほかは `arg0.getOrderNo()`。括弧を忘れると、エラーにならず、条件がいつも偽になる。
- **文字列と数値のほかは、`String(…)` にして比べる。** 列挙型、日付、`BigDecimal` が当たる(`String(arg1) === "800.00"`)。大小は `Number(arg1) >= 5000` と比べる。
- **条件に合わないときは、`proceed()` を返す。** 値がないまま終わると、失敗になる。null を返すなら `null` と書く。
- オブジェクトだけを返すときは、`({id: 1})` と括弧で囲む。
- JPA のエンティティを、setter で書き換えない。データベースまで変わる。`copy` を使う。

### 登録して、効いたことを確かめる

```bash
sidedoor stub put stubs      # ineffective: が出たら、理由を読む。そのままでは効かない
# 条件に合うリクエストと、合わないリクエストを、両方送る
sidedoor stub list           # runs、replaced、failed、skipped の回数を見る
```

登録できたことは、効いたことを意味しない。リクエストの結果と、回数の両方で確かめる。

| `stub list` の回数 | 意味 |
| :--- | :--- |
| `runs=0` | 呼ばれていない。横取りするアスペクトの範囲の外か、同じ Bean の中の `this.method()`。`skipped` が 1 以上なら、先に動くスタブが `proceed()` を呼んでいない |
| `runs` が 1 以上で `replaced=0` | `proceed()` の結果を、いつもそのまま返している。更新だけを取り消すスタブなら、これで正常。差し替えるつもりなら、条件に合っていないので、括弧の忘れと、`String(…)` の忘れを疑う |
| `failed` が 1 以上 | スクリプトの誤り。理由が一緒に出る |

### 更新だけを取り消す

サービスのコードも SQL も本物を動かし、データベースの更新だけを取り消す。**最も外側の `@Transactional` のメソッド**に登録する。内側に当てると、外側の確定が `UnexpectedRollbackException` で失敗する。

```javascript
const tx = Java.type("org.springframework.transaction.interceptor.TransactionAspectSupport").currentTransactionStatus()
const result = proceed()
tx.flush()            // JPA で、まだ送っていない SQL を送る
tx.setRollbackOnly()  // 更新だけを取り消す
result
```

- **`const tx = …` は、`proceed()` より先に書く。** トランザクションの外で動いていれば、本物を動かす前に `NoTransactionException` で止まる。後に書くと、更新が確定してから止まる。
- `tx.flush()` を省くと、JPA では SQL を送らずに終わることがあり、重複キーなどの失敗を見落とす。
- **データベースの外への作用は取り消せない。** 決済、メール、メモリに持つ状態などは、ソースで確かめ、先に別のスタブで差し替える。
- **本番の内容を送る前に、スタブが効くことを確かめる。** 効いていなければ、更新がそのまま確定する。残っても差し支えない内容で1回送り、更新が残っていないことを見る(記録していれば、`sidedoor record list` に `marks: rolledBack` と出る)。1件も残せないなら、先に例外を投げるだけのスタブを同じメソッドに当てて送り、そのとおりに失敗することを確かめてから、上のものに置き換える。

`@Transactional` を使わず、メソッドの中で `TransactionTemplate` を使っているときと、上の形が `NoTransactionException` になるときは、外側にトランザクションを作る。

```javascript
const manager = appctx.getBean(Java.type("org.springframework.transaction.PlatformTransactionManager").class)
const Template = Java.type("org.springframework.transaction.support.TransactionTemplate")
new Template(manager).execute(tx => {
    const result = proceed()
    tx.flush()
    tx.setRollbackOnly()
    return result
})
```

## 終わるとき

1. `sidedoor record stop` で記録を止める。記録には、引数と戻り値が残る。パスワードなどは隠れるが、氏名などは残るので、報告に写す値は必要なものだけにする。
2. 自分が登録したスタブを残すか外すかは、頼まれた内容に合わせる。外すときは `sidedoor stub remove stubs` で、自分の分だけを外す。残すなら、対象アプリを再起動すると消えることと、`sidedoor stub put stubs` で戻せることを伝える。
3. 報告には、原因のメソッドと根拠、当てたスタブとそれが効く範囲、確かめたこと、確かめていないことを書く。スタブは再現や診断のためのもので、アプリの不具合を直すものではない。
