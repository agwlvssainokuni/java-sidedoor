# ユーザガイド

sidedoor を自分のアプリに組み込み、Web コンソールと CLI で使うための手引きです。先に動くところを見たいときは、[demo で試す](../demo/README.md)から始めてください。

1. [プロジェクトに組み込む](#1-プロジェクトに組み込む)
2. [Web コンソールを使う](#2-web-コンソールを使う)
3. [CLI を使う](#3-cli-を使う)
4. [スクリプトを書く](#4-スクリプトを書く)
5. [困ったとき](#5-困ったとき)

> **本番環境には組み込まないでください。** 接続できる人は、だれでも任意のメソッドとスクリプトを実行できます。開発とテストの環境だけで使ってください。

## 1. プロジェクトに組み込む

Java 25 以上と、Spring Boot 4.2 系に対応します(4.1 系は[下の補足](#spring-boot-41-系のアプリに組み込む)を見てください)。例は Gradle(Kotlin DSL)で示します。Maven では、同じ座標を `dependencies` に書きます。

### 1.1 ライブラリを用意する

**対象アプリに組み込む core** は、公開リポジトリには置いていません。[Releases](https://github.com/agwlvssainokuni/java-sidedoor/releases) の zip を、手元の Maven リポジトリに展開します。Gradle からも Maven からも使えます。

```bash
curl -fLO https://github.com/agwlvssainokuni/java-sidedoor/releases/download/v0.1.2/java-sidedoor-core-maven.zip
mkdir -p ~/.m2/repository
unzip java-sidedoor-core-maven.zip -d ~/.m2/repository
```

`~/.m2/repository` に入れたくなければ、好きなフォルダに展開し、ビルドの設定でそのフォルダを指定します(1.2 の例のコメント。Maven では `<repositories>`)。

自分でビルドするなら、次のようにします。`~/.m2/repository` に入ります。

```bash
git clone --branch v0.1.2 --depth 1 https://github.com/agwlvssainokuni/java-sidedoor.git
cd java-sidedoor
./gradlew :core:publishToMavenLocal
```

**Web コンソールと CLI** は、[Releases](https://github.com/agwlvssainokuni/java-sidedoor/releases) から、core と同じ版の `java-sidedoor-webconsole.jar` と `java-sidedoor-cli.jar` を取ります。自分で作るなら、`./gradlew :webconsole:bootJar :cli:jar` を実行します(Node.js が必要です。jar は `webconsole/build/libs` と `cli/build/libs` にできます)。

版ごとの違いは、[変更点](../CHANGELOG.md)にあります。

### 1.2 依存とアスペクトを加える

本番用の jar に入らないように、**ビルドで指定したときだけ組み込む**形を勧めます。次の例では、`-Psidedoor` を付けたときだけ、依存と `src/sidedoor/java` のソースが加わります。

`build.gradle.kts`:

```kotlin
repositories {
    mavenLocal()    // 別のフォルダに展開したなら maven { url = uri("/path/to/folder") }
    mavenCentral()
}

if (providers.gradleProperty("sidedoor").isPresent) {
    sourceSets.main { java.srcDir("src/sidedoor/java") }
    dependencies {
        implementation("cherry.sidedoor:java-sidedoor-core:0.1.2")
        implementation("org.springframework.boot:spring-boot-starter-aspectj")   // スタブと記録に使う
    }
}
```

次に、**スタブで差し替えられる範囲と、記録に残る範囲**を決めるアスペクトを1つ置きます。メソッドを呼ぶだけなら、アスペクトは要りません。

`src/sidedoor/java/com/example/sidedoor/StubAspect.java`:

```java
package com.example.sidedoor;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

import cherry.sidedoor.stub.StubInterception;

@Aspect
@Component
public class StubAspect {

    private final StubInterception stubs;

    public StubAspect(StubInterception stubs) {
        this.stubs = stubs;
    }

    @Around("execution(* com.example.service..*(..)) || execution(* com.example.repository..*(..))")
    public Object around(ProceedingJoinPoint pjp) throws Throwable {
        return stubs.around(pjp);
    }
}
```

```bash
./gradlew bootJar -Psidedoor    # sidedoor 入り
./gradlew bootJar               # sidedoor なし(本番用)
```

範囲は、次のように決めます。

- **末端(リポジトリ、Mapper、DAO、外部サービスのクライアント)も入れます。** 記録を比べたときに、原因の場所が細かく分かります。
- Spring Data のリポジトリは、`execution(* com.example.repository..*(..))` のように書きます。`within` は当たりません。
- パッケージが機能ごとに分かれているアプリでは、アノテーションで範囲を示せます。

  ```java
  @Around("within(com.example..*) && !within(jakarta.servlet.Filter+)"
          + " && (@within(org.springframework.stereotype.Service)"
          + " || @within(org.springframework.stereotype.Component)"
          + " || @within(org.springframework.stereotype.Repository))"
          + " || execution(* com.example..*Repository.*(..))")   // Spring Data のリポジトリ
  ```

> `@Component` を範囲に入れるときは、`!within(jakarta.servlet.Filter+)` でサーブレットフィルターを必ず除いてください。フィルターがプロキシになると、アプリが起動しなくなることがあります。`final` のクラスも、同じ理由で範囲に入れられません。

### 1.3 共有キーを設定する

対象アプリと、Web コンソールと、CLI に、同じ値を設定します。キーが違う要求は 401 になります。

```bash
export SIDEDOOR_API_KEY=$(openssl rand -hex 16)
```

キーはコードや設定ファイルに書かず、環境変数で渡してください。設定しなければ、対象アプリに接続できる人はだれでも操作できます。このとき、起動のログに警告が出ます。

### 1.4 Spring Security の設定に加える

Spring Security を使っているアプリでは、`/sidedoor/**` を許可し、CSRF 保護の対象から外します。

> **必ず先に[共有キー](#13-共有キーを設定する)を設定してください。** この設定を加えると、Spring Security は `/sidedoor/**` を保護しなくなり、守るのは共有キーだけになります。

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

1.2 のように分けて組み込むときは、アプリの設定に手を入れずに、`src/sidedoor/java` へ専用の設定を置く方法もあります。`@Configuration` を付けたクラスを1つ作り、次のメソッドを入れます。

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

**この方法は、アプリが自分で `SecurityFilterChain` を定義しているときだけ使えます。** 定義していないアプリに加えると、Spring Boot の既定の保護が働かなくなり、ほかのパスがすべて無防備になります。

### 1.5 組み込めたことを確かめる

対象アプリを起動し、Bean の一覧を取ります。

```bash
curl -H "X-Sidedoor-Api-Key: $SIDEDOOR_API_KEY" http://localhost:8080/sidedoor/v1/beans
```

| 応答 | 意味 |
| :--- | :--- |
| `{"beans":[…]}` | 組み込めている |
| `{"code":"UNAUTHORIZED",…}` | 組み込めているが、共有キーが違う |
| `code` のない 401、403、302 | Spring Security が止めている。[1.4](#14-spring-security-の設定に加える) の設定を確かめる。設定してあるなら、組み込まれていない(下の補足) |
| `code` のない 404 | 組み込まれていない(`-Psidedoor` の付け忘れなど)か、URL のコンテキストパスが違う |

Spring Security を使うアプリでは、**組み込み忘れても 401 や 302 になります**。「見つからない」というエラーの画面も、保護されているためです。迷ったら、jar の中身を確かめてください。

```bash
unzip -l build/libs/アプリ.jar | grep java-sidedoor-core    # 何も出なければ、組み込まれていない
```

次に、[Web コンソール](#2-web-コンソールを使う)でスタブを1つ登録し、そのメソッドを使う操作を、アプリでしてみてください。スタブ一覧の「まだ動いていません」が、数秒で「1回動き…」に変われば、アスペクトの範囲にも入っています。登録したときに「効かない見込みです」と出たら、続けて出る理由を見て直してください。

### 1.6 起動時にスタブを登録する

スタブは対象アプリのメモリにあり、再起動すると消えます。いつも使うものは、ファイルに置いて起動時に登録できます。

`src/sidedoor/java/com/example/sidedoor/StubLoader.java`:

```java
package com.example.sidedoor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import cherry.sidedoor.stub.StubFileLoader;

@Component
public class StubLoader implements SmartInitializingSingleton {

    private final StubFileLoader loader;

    public StubLoader(StubFileLoader loader) {
        this.loader = loader;
    }

    @Override
    public void afterSingletonsInstantiated() {
        try {
            loader.load(Path.of("stubs"));   // アプリを起動した場所から見たパス
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
```

ファイルの置き方は、[CLI](#31-ファイルの置き方) と同じです。誤りのあるファイルは、ログに警告を出して飛ばし、起動は続きます。効かない見込みのスタブも、登録したうえで警告を出します。ディレクトリそのものがなければ、起動に失敗します。

### 1.7 対象アプリの設定

| 設定 | 環境変数 | 既定 | 内容 |
| :--- | :--- | :--- | :--- |
| `sidedoor.api.key` | `SIDEDOOR_API_KEY` | (なし) | 共有キー |
| `sidedoor.api.header` | `SIDEDOOR_API_HEADER` | `X-Sidedoor-Api-Key` | 共有キーを載せるヘッダの名前。変えるときは、Web コンソールと CLI にも同じ値を設定する |
| `sidedoor.api.enabled` | `SIDEDOOR_API_ENABLED` | `true` | `false` にすると、組み込んだまま HTTP API を閉じる |
| `sidedoor.recording.mask` | `SIDEDOOR_RECORDING_MASK` | `password,passwd,pwd,passphrase,secret` | 記録で値を隠す名前([記録に残る値](#記録に残る値)) |

### 1.8 補足

- **DevTools**: 設定は要りません。再起動すると、登録したスタブは消えます。
- **JPA のエンティティ**: 遅延読込みの関連を持つものは、そのままでは結果に表示できません。依存に `tools.jackson.datatype:jackson-datatype-hibernate7`(版は Spring Boot が管理します)を加えると、読み込んでいない関連を null として表示します。ただし、**アプリ自身の JSON の応答も変わり**、JPA の `@Transient` の項目が出なくなります。避けるには、`spring.jackson.find-and-add-modules=false` を加えます(sidedoor の表示には効いたままです)。
- **ブラウザから対象アプリの API を直接呼ぶとき**: 別のサイトのページからの要求は、403 で拒否します。間にリバースプロキシがあるときは、`Host` ヘッダを書き換えないでください。Web コンソールを使うときは、関係ありません。
- **GraalVM の警告**: 初めてスクリプトを動かしたときに、ログに出ます。動作に影響はありません。抑えるには、`--enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow -Dpolyglot.engine.WarnInterpreterOnly=false` を付けて起動します。

#### Spring Boot 4.1 系のアプリに組み込む

4.1.4 で動くことを確かめています。ただし、Gradle の `platform(...)` で Spring Boot の版をそろえているアプリでは、sidedoor に合わせて 4.2 系に上がります。4.1 系のままにするには、`enforcedPlatform(...)` を使ってください。`io.spring.dependency-management` プラグインや、Maven の `spring-boot-starter-parent` を使うアプリでは、版は変わりません。

認可(`@PreAuthorize`)やトランザクションとスタブの順など、組合せの詳細は[構成と振る舞い](architecture.md#37-spring-securityspring-data-jpadevtools-との組合せ)にあります。

## 2. Web コンソールを使う

### 2.1 起動する

```bash
export SIDEDOOR_API_KEY=…                                    # 対象アプリと同じ値
export SIDEDOOR_CONSOLE_BACKENDURL=http://localhost:8080     # 対象アプリの URL
java -jar java-sidedoor-webconsole.jar
```

<http://localhost:9090/> を開きます。共有キーは Web コンソールが付けるので、ブラウザで入れる必要はありません。

`java -jar java-sidedoor-webconsole.jar --help` で主な設定と既定値を、`--version` で版を表示します(どちらもサーバは起動しません)。

| 設定 | 環境変数 | 既定 | 内容 |
| :--- | :--- | :--- | :--- |
| `sidedoor.console.backend-url` | `SIDEDOOR_CONSOLE_BACKENDURL` | `http://localhost:8080` | 対象アプリの URL。コンテキストパスも含める |
| `sidedoor.console.connect-timeout` | `SIDEDOOR_CONSOLE_CONNECTTIMEOUT` | `5s` | 対象アプリへの接続の時間切れ |
| `sidedoor.console.read-timeout` | `SIDEDOOR_CONSOLE_READTIMEOUT` | `5m` | 対象アプリの応答を受け取り終えるまでの時間切れ |
| `sidedoor.api.key` | `SIDEDOOR_API_KEY` | (なし) | 共有キー |
| `sidedoor.api.header` | `SIDEDOOR_API_HEADER` | `X-Sidedoor-Api-Key` | 共有キーを載せるヘッダの名前 |
| `sidedoor.console.users[0].username` / `.password` | `SIDEDOOR_CONSOLE_USERS_0_USERNAME` / `_PASSWORD` | (なし) | 画面を開くときの Basic 認証。パスワードは、そのまま書くか、`{bcrypt}…` の形のハッシュで書く |
| `server.address` | `SERVER_ADDRESS` | `127.0.0.1` | 待ち受けるアドレス |
| `server.port` | `SERVER_PORT` | `9090` | 待ち受けるポート |

既定では、起動したマシンからだけ開けます。ほかのマシンからも使うときは、`SERVER_ADDRESS=0.0.0.0` を付け、**共有キーと Basic 認証の利用者を必ず設定してください。**

### 2.2 メソッドを呼ぶ

![「呼出し」のタブ。クラスとメソッドを選び、引数のスクリプトを実行した結果が出ている](images/console-invoke.png)

1. 「クラス」に、パッケージを含むクラス名を入れます。途中まで入れると候補が出ます。Spring Data のリポジトリは、インタフェースの名前を入れます。
2. 「メソッド」を選びます。
3. 「引数のスクリプト」に、引数を配列で書きます(`[3, 4]`)。引数のないメソッドでは、空のままにします。
4. 「実行」を押します。Ctrl(Cmd)+Enter でも実行できます。

同じ型の Bean が複数あるときだけ、「Bean」で選びます。

トランザクションや認可も働きます。`@PreAuthorize` などの付いたメソッドは、ログインしていない扱いになるので、「Access Denied」で失敗します。呼ぶには、[スクリプトの中で認証を設定します](architecture.md#spring-security)。

右の「履歴」を選ぶと、前に使った対象とスクリプトに戻せます。

### 2.3 戻り値を差し替える

![「スタブ」のタブ。戻り値のスクリプトを登録したところ](images/console-stub.png)

1. 「スタブ」のタブで、クラスとメソッドを選びます。
2. 「戻り値のスクリプト」を書きます。いつも同じ値なら値だけ、元の引数で分けるなら `arg0`、元の処理を呼ぶなら `proceed()` を使います([書き方](#4-スクリプトを書く))。
3. 「登録」を押します。すぐに効き、「解除」を押すか対象アプリを再起動するまで続きます。

同じメソッドに複数のスタブを登録するときは、「スタブの名前」を付けます([複数のスタブ](#45-1つのメソッドに複数のスタブを当てる))。1つだけなら、空のままで構いません。

右の「スタブ一覧」で、効いているかを確かめられます。

![スタブ一覧。それぞれのスタブが動いた回数と、そのうち結果を差し替えた回数が出ている](images/console-stub-list.png)

| 表示 | 意味 |
| :--- | :--- |
| 効かない見込み: … | 登録はできたが、`final` のメソッドや、アスペクトの範囲の外のメソッドなど、スタブの効かない所に登録している。続けて出る理由を見て、登録先か、アスペクトの範囲を直す |
| まだ動いていません | 登録してから、一度も呼ばれていない。呼んだはずなら、[アスペクトの範囲](#12-依存とアスペクトを加える)に入っていない |
| まだ動いていません。先に動くスタブが結果を返しています | 同じメソッドの、名前の順で前にあるスタブが、`proceed()` を返さずに結果を返した([複数のスタブ](#45-1つのメソッドに複数のスタブを当てる)) |
| 5回動き、うち4回は結果を差し替えました | 残りの1回は、条件に合わず、元の処理の結果をそのまま返した |
| 2回動きましたが、結果は差し替えていません | 条件に合う引数で呼ばれていない。または、更新だけを取り消すスタブである(正常) |
| 3回動き、失敗しました | スクリプトに誤りがある。対象アプリには例外が届いている。下に、最後の失敗の理由が出る |

作ったスタブは、ファイルに残せます。

- **1つだけ**: 「スタブ」のタブの「保存」を押すと、いまのスクリプトがファイルになります。
- **登録済みのものをすべて**: 「スタブ一覧」の下の「まとめて保存」を押すと、ZIP になります。中は `<クラス名>/<メソッド>.js`(名前があれば `<メソッド>@<名前>.js`)の形なので、展開したディレクトリを、そのまま [CLI](#3-cli-を使う) や[起動時の登録](#16-起動時にスタブを登録する)に使えます。

スタブは、対象アプリを再起動すると消えます。画面を開いたままなら、「対象アプリが起動し直したので、3件のスタブが失われました。」と出るので、「登録し直す」を押すと元に戻せます。画面を閉じると戻せないので、残したいものは保存してください。

### 2.4 記録して比べる

「1回目は成功するのに、2回目は失敗する」リクエストの原因を探し、失敗しないようにするスタブを作ります。

**1. 記録する。** 「記録」のタブで「記録を始める」を押し、対象アプリに同じリクエストを2回送ります。画面からでも、テストツールからでも構いません。

![「記録」のタブ。2つのリクエストが並び、成功が基準に、失敗が比較先に選ばれている](images/console-records.png)

**2. 比べる。** 同じリクエストの成功(基準)と失敗(比較先)は、自動で選ばれます。違う組を比べたいときは、選び直します。「比べる」を押すと、失敗しないようにするためのスタブが、まとめて出ます。

![「まとめてスタブにする」。失敗の原因と、その先で行われなかった処理が、チェックの入った状態で並んでいる](images/console-together.png)

**3. まとめて登録する。** 内容を確かめて「○件のスタブを登録」を押します。失敗の原因が複数重なっていても、1回で済みます。

- 差し替えるのは、リポジトリや外部サービスのクライアントのような、末端の処理だけです。それを使う処理は、本来のコードが動きます。
- **「ほかのリクエストにもこの結果を返します」と出たものは、別の注文などにも効きます。** 在庫を減らす処理のように、注文番号を受け取らない呼出しで出ます。在庫が足りないのに注文が通る、といった間違った成功になるので、確かめ終わったら解除してください。
- ほかの「注意」は、記録と同じにできなかった点などです。「スタブのタブで直す」を押すと、スクリプトを直してから登録できます。
- 「差し替えなくてよいと見込んだもの」には、結果が同じだった処理などが入っています。必要なら、チェックを入れて一緒に登録します。

**4. もう一度送る。** 何度送っても成功します。まだ失敗するときは、もう一度比べるか、次の[1つずつ確かめる](#1つずつ確かめる)か、[更新だけを取り消す](#更新だけを取り消す)を試します。

**失敗を待たずに用意することもできます。** 成功した記録の「内容」を開き、「この記録をまとめてスタブにする」を押します。データを1件使い切らずに済みます。ただし、顧客や在庫の参照も、記録したときの値に差し替わります。いまの値を見せたいものは、チェックを外してください。

別のリクエストの分は、スタブの名前が変わるので、先に登録した分も効いたままです([複数のスタブ](#45-1つのメソッドに複数のスタブを当てる))。

#### 1つずつ確かめる

「まとめてスタブにする」の下に、比べた結果の詳細が出ます。失敗の原因を知りたいときや、まとめて登録したくないときに使います。

![比較の結果。「スタブの候補」に、戻り値の食い違ったメソッドと、それぞれの引数と戻り値が出ている](images/console-comparison.png)

- **スタブの候補**は、最も見込みのある1つです。原因と断定するものではありません。合わなければ、「違いの一覧」のほかのものを試します。
- **違うところ**には、戻り値の中で値の違う場所が出ます。`lines[0].stock: 5 → 0` なら、`lines` の1件目の `stock` が、基準では 5、比較先では 0 です。戻り値の表示が同じに見えるときも、ここで違いが分かります。
- **片方だけの呼出し**は、初回だけの読込みや、失敗したために行わなかった処理などです。それだけでは、原因とは限りません。
- 「記録した呼出しの外で失敗した可能性があります」と出たときは、トランザクションの確定時などに失敗しています。スタブの候補ではなく、[更新を取り消すスタブ](#更新だけを取り消す)を使います。
- **比べられなかったところ**が出たときは、そこに原因が隠れていることがあります。候補が合わなければ、そのメソッドの戻り値を、「呼出し」のタブなどで確かめます。

「基準と同じ結果のスタブを用意」を押すと、その処理だけを、成功したときと同じ結果にするスクリプトが入ります。内容を確かめて「登録」を押します。

![記録から作ったスクリプトと、「スクリプトの形」の選択肢](images/console-recorded-script.png)

| スクリプトの形 | 使うとき |
| :--- | :--- |
| この引数のときだけ返す | 普段はこれ。引数の違う呼出しには影響しない |
| いつも返す | 引数が毎回変わるなど、条件では区別できないとき。ほかの処理でも、元の処理が動かなくなる |

「スタブの名前」には、引数の値から作った名前が入ります。「注意」が出たら、記録と同じにできなかった点があります。スクリプトの先頭のコメントを確かめ、必要なら書き足します。

別の原因で失敗したら、もう一度比べて、くり返します。

#### 更新だけを取り消す

比較の結果の「更新を取り消す場所」から、「取消しのスタブを用意」を押すと、元の処理を最後まで動かし、データベースの更新だけを取り消すスクリプトが入ります。更新のリクエストを、データを戻さずに何度でも送れます。

- **まだ処理していないデータで試します。** すでに登録された注文番号などでは、重複で失敗します。
- **データベースの外への作用は取り消せません。** 決済、メールの送信、外部の API などは、それぞれ別のスタブで差し替えてください。

#### 記録に付く印

| 印 | 意味 |
| :--- | :--- |
| スタブで差し替え | スタブが結果を差し替えた呼出しがある。本物の成功とは限らない。スタブのスクリプトが失敗したときにも付く |
| 更新を取り消し | 成功と返ったが、データベースの更新は残っていない |

#### 記録に残る値

記録には、引数と戻り値が残ります。対象アプリのメモリに新しいものから100件まで保持し、「全消去」を押すか再起動すると消えます。

パスワードなどの値は、`***(a1b2c3)` のような印に置き換わります。かっこの中が同じなら、同じ値です。次のものを隠します。

- 名前に `password`、`passwd`、`pwd`、`passphrase`、`secret` を含む引数や項目の値
- クラスやメソッドの名前にこれらを含むときの、文字列の引数と戻り値
- パスワードのハッシュ値と、JWT

隠す名前は `sidedoor.recording.mask` で変えられます。**書いた名前は、既定の名前に追加されず、置き換わります。** `token` を足すなら、既定の名前も書いてください。

```bash
export SIDEDOOR_RECORDING_MASK=password,passwd,pwd,passphrase,secret,token
```

- **すべてを隠せるわけではありません。** 名前から分からない平文や、JSON などの文字列に埋め込まれた平文は残ります。本物の個人情報や秘密の値を扱う環境では使わないでください。
- 隠した値は、記録から作るスクリプトにも入りません。パスワードを照合する処理では、作ったスタブを当てても照合に失敗します。更新を取り消すスタブを使うか、テスト用のデータだけを扱う環境で、設定を空にしてください。

見分け方の詳細は、[構成と振る舞いの「秘密の値」](architecture.md#秘密の値)にあります。

#### 記録に残らないもの

- アスペクトの範囲にないメソッド
- 同じクラスの中の呼出し(`this.method()`)
- 別のスレッドの処理(`@Async`、`CompletableFuture` など)
- 記録を始める前に受け付けたリクエストと、記録した呼出しが1つもないリクエスト

## 3. CLI を使う

ファイルに置いたスクリプトを、まとめて実行します。CI で使えます。

```bash
export SIDEDOOR_API_KEY=…                       # 対象アプリと同じ値
export SIDEDOOR_URL=http://localhost:8080       # 対象アプリの URL
alias sidedoor='java -jar /path/to/java-sidedoor-cli.jar'
```

`alias` は、シェルスクリプトや CI の中では働きません。そこでは、`java -jar /path/to/java-sidedoor-cli.jar invoke calls` のように、そのまま書いてください。

対象アプリで共有キーのヘッダの名前を変えているときは、環境変数 `SIDEDOOR_API_HEADER` に同じ名前を設定します。

### 3.1 ファイルの置き方

`<クラス名>/<メソッド>.js` という名前で置きます。Web コンソールの「保存」で作ったファイルや、「まとめて保存」の ZIP を展開したものも、そのまま使えます。

```text
stubs/
└── com.example.service.PriceService/
    ├── calculate.js
    ├── find(String).js          オーバーロードは、引数の型で区別する
    ├── find(String,int).js
    └── find(String,int)@A-001.js   同じメソッドの2つ目からは、@ の後に名前を付ける
```

同じメソッドのスタブを複数置くと、名前の順につながります([4.5](#45-1つのメソッドに複数のスタブを当てる))。

呼出しで、同じ型の Bean が複数あるときは、ファイルの先頭に `// @bean: 名前` と書いて選びます。

### 3.2 コマンド

| コマンド | 内容 |
| :--- | :--- |
| `sidedoor invoke DIR…` | ファイルごとに、メソッドを呼び出す。中身は引数のスクリプト |
| `sidedoor stub put DIR…` | ファイルごとに、スタブを登録する。中身は戻り値のスクリプト。登録できても効かない見込みなら、`ineffective:` に理由が、最後の行に件数が出る(終了コードは 0)。`--replace` を付けると、ファイルにないスタブを外す |
| `sidedoor stub remove DIR…` | ファイルに対応するスタブを解除する |
| `sidedoor stub show DIR…` | ファイルに対応するスタブの、登録内容を表示する |
| `sidedoor stub list` | 登録済みのスタブを一覧する。`--class` でクラスを絞れる |
| `sidedoor stub clear` | 登録済みのスタブをすべて解除する。`--class` でクラスを絞れる |
| `sidedoor record …` | リクエストを記録して比べる([3.4](#34-記録して比べる)) |

**ファイルを消したり、名前を替えたりしたときは、`--replace` を付けます。** 付けなければ、前に登録したスタブが残ります。

```bash
sidedoor stub put stubs --replace    # 登録済みのスタブを、stubs の中身と同じにする
```

ほかの人が登録したスタブも外れるので、対象アプリを共有しているときは気を付けてください。1件でも登録に失敗したときと、ファイルが1件もないときは、何も外さず、終了コードは 1 になります。

次のオプションは、どのコマンドでも使えます。コマンドの前にも後ろにも書けます。

| オプション | 内容 |
| :--- | :--- |
| `--url URL` | 接続先。`SIDEDOOR_URL` より優先する。どちらもなければ `http://localhost:8080` |
| `--format json` | 結果を JSON で出す |
| `--basic-auth USER:PASS` | Basic 認証を付ける。Web コンソールやリバースプロキシを経由するときや、対象アプリの利用者として呼ぶときに使う |
| `--header "NAME: VALUE"` | ヘッダを加える。複数書ける |
| `--help`、`--version` | 使い方と、CLI の版を表示する。`invoke` などの `--help` には、ファイルの置き方や中身の書き方も出る |

### 3.3 結果を判定する

1件ごとに `OK` か `NG` が、最後に合計が出ます。失敗があっても、残りのファイルを続けます。

```text
NG calls/com.example.service.PriceService/calculate.js
  target: com.example.service.PriceService#calculate
  error: ARGUMENT_MISMATCH (HTTP 422): 引数の数が違います: calculate(long,long) の引数は 2 個ですが、スクリプトの値は 1 個です
total=3 ok=2 ng=1
```

| 終了コード | 状況 |
| :---: | :--- |
| 0 | すべて成功。ファイルが1件もないときも含む(標準エラーに案内が出る) |
| 1 | 失敗が1件以上。接続できないときや、呼び出したメソッドが例外を投げたときも含む |
| 2 | 引数の誤り、ディレクトリがない。対象アプリには何も送っていない |

次のファイルも `NG` になります。

- 同じスタブを指すファイルが、ほかにある(`find.js` と `find(String).js` など)。
- ファイル名を読めない。Linux の CI で日本語の名前を使うときは、`LC_ALL=C.UTF-8` などを設定する。

`CompletableFuture` などを返す非同期のメソッドは、終わるのを待って(60秒まで)、その値か例外で判定します。

`invoke` は、戻り値が期待どおりかを判定しません。確かめるときは、`--format json` の出力([形](architecture.md#4-cli))を `jq` などで調べてください。

### 3.4 記録して比べる

[Web コンソールの「記録」](#24-記録して比べる)と同じことを、コマンドで行えます。「1回目は成功するのに、2回目は失敗する」リクエストの原因を探し、失敗しないようにするスタブを作るところまで、端末だけで済みます。

**1. 記録する。** 記録を始めてから、対象アプリに同じリクエストを2回送ります。

```bash
sidedoor record start
```

**2. 比べる。** 最も新しい失敗と、同じリクエストの成功を比べます。

```bash
sidedoor record compare
```

違いが終わった順に並び、最後に要点が出ます(違いの一部を略しています)。

```text
base=#1 target=#2
[1] VALUE com.example.repository.StockRepository#findByCode(java.lang.String)
  base: ("P002") -> Optional[Stock{code="P002", quantity=100}]
  target: ("P002") -> Optional[Stock{code="P002", quantity=99}]
  place: quantity: 100 -> 99
[3] EXCEPTION com.example.gateway.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
  base: ("A-1", 800.00) -> PaymentReceipt{paymentNo="PAY-A-1", orderNo="A-1"}
  target: ("A-1", 800.00) -> threw com.example.gateway.DuplicatePaymentException: 決済を受け付け済みです: A-1
differences=5
rollback: com.example.service.OrderService#place(java.lang.String,int)
candidate: [3] EXCEPTION com.example.gateway.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)
```

`candidate` が、最も見込みのある候補です。原因と断定するものではありません。

**3. スタブを作って登録する。** 失敗の原因と、その先で行われなかった処理を、成功したときと同じ結果にするファイルを、まとめて作ります。作っただけでは効かないので、中身を確かめてから登録します。

```bash
sidedoor record stub stubs     # stubs/<クラス名>/<メソッド>@<引数の値>.js を作る
sidedoor stub put stubs        # 登録する
```

```text
compared: base=#1 target=#2
OK stubs/com.example.gateway.PaymentGateway/charge(String,BigDecimal)@A-1,800.00.js
  target: com.example.gateway.PaymentGateway#charge(java.lang.String,java.math.BigDecimal)@A-1,800.00
  form: CONDITIONAL
OK stubs/com.example.repository.OrderRepository/insert(Order)@A-1,C001,P002,1.js
  target: com.example.repository.OrderRepository#insert(com.example.repository.Order)@A-1,C001,P002,1
  form: CONDITIONAL
total=2
```

`warning` が出たら、記録と同じにできなかった点や、ほかのリクエストにも効くことなどを知らせています。ファイルの先頭のコメントを確かめ、必要なら書き足します。

**4. もう一度送る。** これで、同じリクエストが何度でも成功します。まだ失敗するときは、2 に戻るか、次のどちらかを試します。

- **1つの違いの分だけを作る**: `record compare` に `[1]` のように出る番号で選びます。例: `sidedoor record stub stubs --difference 1`
- **更新だけを取り消す**: `rollback` のメソッドに、元の処理を動かして更新だけを取り消すスタブを作ります。例: `sidedoor record stub stubs --rollback`。決済やメールの送信のような、データベースの外への作用は取り消せません。その処理が2回目に失敗するときは、2 に戻って、そのスタブも作ります。くわしくは[更新だけを取り消す](#更新だけを取り消す)を見てください。

終わったら、`sidedoor record stop` で記録を止めます。

| コマンド | 内容 |
| :--- | :--- |
| `sidedoor record start`、`stop`、`status` | 記録を始める、止める、記録しているかを確かめる |
| `sidedoor record list` | 記録したリクエストを、新しい順に一覧する。`#3` のような番号が付く |
| `sidedoor record show 3` | 番号 3 の記録の、呼出しの順番、引数、戻り値を表示する。`#3` と書くなら、シェルのコメントにならないよう、引用符で囲む |
| `sidedoor record compare` | 2つの記録を比べる |
| `sidedoor record stub DIR` | 成功した記録と同じ結果になる、スタブのファイルをまとめて作る |
| `sidedoor record clear` | 記録をすべて消す |

| `compare` と `stub` のオプション | 内容 |
| :--- | :--- |
| `--base 1`、`--target 3` | 比べる記録を番号で選ぶ。番号は `record list` で確かめる(記録を消しても、1 には戻らない)。片方だけを指定すると、もう片方は自動で選ばれる |

| `stub` のオプション | 内容 |
| :--- | :--- |
| `--difference N` | まとめる代わりに、`[N]` の違いの分だけを作る |
| `--rollback` | 更新だけを取り消すスタブを作る |
| `--always` | `--difference` と一緒に使う。引数によらず、いつも同じ結果を返す形にする。引数が毎回変わるときに使う。ほかの処理でも、元の処理が動かなくなる |
| `--force` | 内容の違う、同じ名前のファイルを置き換える。付けなければ、直した内容を消さないよう、エラーになる |

**別のリクエストの分も足す。** 同じメソッドに、別の注文なども対応させるときも、同じ手順です。別のリクエストを2回送り、`record stub` でファイルを作り、`stub put` で登録します。ファイルは `<メソッド>@<引数の値>.js` という名前になるので、先に作った分は残り、どちらも効きます([複数のスタブ](#45-1つのメソッドに複数のスタブを当てる))。

**CI で使う。** `--format json` を付けると、比べた結果を JSON で受け取れます。候補は、`differences` の中の `suggested` 番目です(0 から数えます。違いがなければ `suggested` はありません)。

```bash
sidedoor record compare --format json |
  jq -r 'if .suggested == null then "違いなし" else .differences[.suggested].target | .className + "#" + .method end'
```

`record compare` の終了コードは、比べられれば 0 です。違いがあっても 1 にはなりません。比べる相手がないときは 1 です。

### 3.5 AI エージェントに使わせる

Claude Code などの AI エージェントに、CLI と HTTP API での進め方を伝える手順書(Skill)があります。「記録して比べる」「メソッドを呼ぶ」「スタブを書く」の手順と、間違えやすい所をまとめたものです。

対象アプリのプロジェクトのルートで、次のように置きます。

```bash
mkdir -p .claude/skills/sidedoor
curl -fsSL -o .claude/skills/sidedoor/SKILL.md \
  https://raw.githubusercontent.com/agwlvssainokuni/java-sidedoor/main/skills/sidedoor/SKILL.md
```

コミットすれば、チームで同じものを使えます。自分のすべてのプロジェクトで使うときは、`~/.claude/skills/sidedoor/` に置きます。

エージェントを起動する端末で、[CLI の環境変数](#3-cli-を使う)を設定しておき、CLI の jar の場所を伝えます。あとは、「同じ注文を2回送ると、2回目が失敗する。原因を調べて」のように頼みます。Skill が使われないときは、`/sidedoor` と書いて指定します。

> **エージェントは、対象アプリの中で任意のコードを動かせるようになります。** 手元の開発用のアプリだけを相手にし、メソッドの呼出しとスタブの登録は、内容を確かめてから許可してください。

> **エージェントが読んだ記録は、AI のサービスに送られます。** パスワードなどは[隠れます](#記録に残る値)が、氏名や住所などは残ります。本物の個人情報が入ったデータベースでは使わないでください。

## 4. スクリプトを書く

スクリプトは JavaScript です。最後の式の値が、引数または戻り値になり、メソッドの宣言の型へ変換されます。

### 4.1 値の書き方

| 渡したい型 | 書き方 |
| :--- | :--- |
| 数値、真偽値、文字列 | `42`、`true`、`"abc"` |
| 16桁以上の整数 | `"9007199254740993"`。数値で書くと、下の桁が変わることがある |
| `BigDecimal`(桁を保つとき) | `"12.30"` |
| 日付、時刻、日時 | `"2026-01-02"`、`"12:34:56"`、`"2026-01-02T12:34:56"` |
| 列挙型 | `"ACCEPTED"` |
| record、POJO、エンティティ | `{id: 1, name: "bob"}` |
| `List`、配列、`Set` | `[1, 2, 3]` |
| `Map` | `{a: 1, b: 2}` |
| `Optional` | 中身の値。空なら `null` |
| ほかの Java の値 | `Java.type("java.time.LocalDate").now()` のように、Java の型を使う |

- **引数のスクリプト**では、引数の並びを配列で書きます。`List` を1つ渡すときは、`[[1, 2, 3]]` と二重にします。
- **オブジェクトだけを返すとき**は、括弧で囲みます(`({id: 1})`)。囲まないと、JavaScript のブロックとみなされます。`(` で始まる行の前の行は、終わりに `;` を付けます。付けないと、前の行の続きとして読まれます。
- 項目の名前の誤りや、小数から整数への変換などは、黙って通さずエラーになります。

### 4.2 使える変数と関数

| 名前 | 内容 | 使える場所 |
| :--- | :--- | :--- |
| `arg0`、`arg1`、…、`args` | 元の引数 | スタブ |
| `proceed()` | 次のスタブか、なければ元の処理を動かし、その戻り値を返す | スタブ |
| `appctx` | Spring の `ApplicationContext`。`appctx.getBean("orderService")` のように、Bean を使える | どちらも |
| `make("a.b.C", {…})` | クラスを指定してオブジェクトを作る。宣言の型がインタフェースのときや、コンストラクタでは作れないときに使う | どちらも |
| `copy(値, {…})` | 一部の項目だけを変えた、新しいオブジェクトを作る。元の値は変わらない([例](#結果の一部だけを変える)) | どちらも |

### 4.3 引数や戻り値の中身を読む

引数と、`proceed()` の戻り値は、Java のオブジェクトです。項目は、**メソッドを呼んで**読みます。

| 値 | 書き方 |
| :--- | :--- |
| record | `arg0.orderNo()` |
| エンティティ、POJO | `arg0.getOrderNo()` |
| `Optional` | `proceed().orElse(null)` |
| 列挙型、日付、`BigDecimal` と比べる | `String(arg1) === "SHIPPED"`、`String(arg1) === "2026-01-02"`、`String(arg1) === "800.00"` |

> **括弧を忘れても、エラーになりません。** `arg0.orderNo === "A-001"` や、`String(…)` のない `arg1 === "SHIPPED"` は、黙って「違う」と判定されます。条件が合わないときは、まずここを確かめてください。

> **`BigDecimal` に `+` を使うと、文字列としてつながります。** `800.00` に `+ 1` を付けると `800.001` になります。足すときは `Number(arg1) + 1` と書きます。端数を正確に保つなら `arg1.add(new (Java.type("java.math.BigDecimal"))("0.10"))` と書きます。

### 4.4 スタブの例

```javascript
// 引数で分け、ほかは元の処理に任せる
arg0 === "A-001" ? {orderNo: "A-001", status: "SHIPPED"} : proceed()
```

```javascript
// 元の処理の結果が 0 のときだけ、1 にする
const count = proceed()
count === 0 ? 1 : count
```

```javascript
// 例外を起こす
throw new (Java.type("java.lang.IllegalStateException"))("異常系の確認")
```

```javascript
// 特定の例外だけを、成功とみなす
let result
try {
    result = proceed()
} catch (e) {
    if (!(e instanceof Java.type("com.example.AlreadyPaidException"))) throw e
    result = {paymentNo: "PAY-1"}
}
result
```

- **null を返すときは、`null` と書きます。** `if (arg0 === "A-001") …` だけのように、値がないまま終わると、失敗になります。
- 戻り値のない(`void`)メソッドでは、`proceed()` を呼ばなければ、元の処理が動きません。何もしないスタブは、`undefined` と書きます。

#### 結果の一部だけを変える

`copy(値, {…})` に、変える項目だけを書きます。書かない項目は、元と同じ値のままです。

```javascript
// 元の処理の結果のうち、在庫だけを変える
copy(proceed(), {quantity: 5})
```

```javascript
// Optional や Page を返すメソッドで、中の値の在庫だけを変える(該当なしは、空のまま返る)
proceed().map(each => copy(each, {quantity: 5}))
```

```javascript
// List を返すメソッドで、すべての要素の在庫だけを変える
Array.from(proceed()).map(each => copy(each, {quantity: 5}))
```

- 項目は、フィールドの名前で書きます。ほかの項目から計算して持っている値は、計算し直されません。
- 内側のオブジェクトの一部を変えるときは、内側にも `copy` を使います(`const order = proceed()` の次の行に、`copy(order, {customer: copy(order.customer(), {name: "bob"})})`)。
- `=>` の後を `{ }` で囲むと、`return` が要ります。忘れると、`Optional` は「該当なし」に、`List` の要素は null になります。
- **`proceed()` で得た JPA のエンティティを、setter で書き換えないでください。** トランザクションの中では、書き換えた値が確定時に保存され、スタブを解除しても元に戻りません。`copy` で新しい値を作って返します。
- `copy` で作った JPA のエンティティは、データベースとつながっていません。そのため、本来の動きと次の点が変わります。
  - その後でアプリがエンティティの項目を書き換えても、`save` を呼ばなければ保存されません。`save` を呼ぶと、`copy` で変えた値も保存されます。
  - 関連先のエンティティ、コレクション、埋込みの値は、元のエンティティと同じものです。アプリがその中身を書き換えると、`save` を呼ばなくても保存されます。

### 4.5 1つのメソッドに複数のスタブを当てる

スタブに名前を付けると、同じメソッドに複数を登録できます。注文ごとに結果を変える、手で書いたスタブと記録から作ったスタブを一緒に使う、といったときに使います。

名前の順に並び、先頭のスタブだけが動きます。スクリプトで `proceed()` を呼ぶと次へ進み、最後は元の処理です。名前のないスタブは、最後になります。

次の表は、ファイルで登録する例です。Web コンソールでは、「スタブの名前」に `A-001` などと入れて登録します。

| 順 | ファイル | スクリプト | `charge("A-002", 800)` のとき |
| :---: | :--- | :--- | :--- |
| 1 | `charge@A-001.js` | `arg0 === "A-001" ? null : proceed()` | 合わないので、次へ進む |
| 2 | `charge@A-002.js` | `arg0 === "A-002" ? null : proceed()` | 合うので、ここで返す |
| 3 | `charge.js` | `proceed()` | 動かない |
| | 元の処理 | | 動かない |

- **条件に合わないときは、必ず `proceed()` を返します。** 返さないと、後ろのスタブも元の処理も動きません。値がないまま終わったときは、失敗になります。
- **動く順**は、Web コンソールの「スタブ一覧」に番号で出ます。CLI の `stub list` も、同じ順に並びます。
- **順を変えたいとき**は、名前の先頭に数字を付けます(`charge@01-A-002.js`)。登録した順は関係ありません。
- 名前には日本語も使えます。ファイル名に使えない文字(`/`、`:`、`?` など)は使えません。

### 4.6 データベースの更新を取り消す

Web コンソールの「[取消しのスタブを用意](#更新だけを取り消す)」が、場所に合った書き方のスクリプトを入れます。自分で書くときは、**最も外側の `@Transactional` のメソッド**に、次のスクリプトを登録します。

```javascript
const tx = Java.type('org.springframework.transaction.interceptor.TransactionAspectSupport').currentTransactionStatus()
const result = proceed()
tx.flush()            // JPA で、まだ送っていない SQL を送る
tx.setRollbackOnly()  // 更新だけを取り消す
result
```

`TransactionTemplate` を使うメソッドでの書き方と、取り消せないものは、[構成と振る舞い](architecture.md#更新を取り消して同じリクエストを何度でも実行する)にあります。

## 5. 困ったとき

### つながらない、拒否される

| 症状 | 原因と直し方 |
| :--- | :--- |
| 対象アプリが「`sidedoor.api.key` が空です」で起動しない | キーを空文字にしている。値を入れるか、環境変数そのものをなくす |
| `UNAUTHORIZED`(401)、画面では「対象アプリが共有キーを受け付けませんでした」 | 対象アプリと、Web コンソールや CLI で、共有キーが違う。それぞれを起動した環境の `SIDEDOOR_API_KEY` を確かめる |
| 画面で「対象アプリの認証が要求を拒否しました」、CLI で `HTTP 401: 応答本文が空です` や `HTTP 302: リダイレクトは追いません` | Spring Security が止めている。[1.4](#14-spring-security-の設定に加える) の設定を加える。GET だけが通るときは、CSRF 保護の対象から外していない |
| 1.4 の設定をしても、上の表示のまま変わらない | 組み込まれていないか、`sidedoor.api.enabled` が `false` になっている。[jar の中身を確かめる](#15-組み込めたことを確かめる) |
| 画面で「対象アプリに sidedoor の API が見つかりません」、CLI で `HTTP 404: 応答が JSON オブジェクトではありません` | URL のコンテキストパスが違うか、組み込まれていない |
| 画面で「同じ版にそろえてください」 | 対象アプリに組み込んだ core と、Web コンソールの版が違う。どちらかを入れ替える。違うままだと、一部の表示や操作が動かないことがある |
| `CROSS_ORIGIN`(403) | 別のサイトのページから、対象アプリの API を直接呼んでいる。[1.8](#18-補足) を見る |
| 画面で「対象アプリへ接続できません」 | 対象アプリが起動していないか、`SIDEDOOR_CONSOLE_BACKENDURL` が違う。つなごうとした URL が、続けて出る |
| ほかのマシンから Web コンソールを開けない | 既定では、起動したマシンからだけ開ける。[2.1](#21-起動する) を見る |

### 対象アプリが起動しなくなった

アスペクトの範囲に、プロキシにできないものが入っています。

| ログに出る文言 | 直し方 |
| :--- | :--- |
| `Exception starting filter […]` | サーブレットフィルターが入っている。`!within(jakarta.servlet.Filter+)` で除く |
| `Cannot subclass final class …` | `final` のクラスが入っている。`!within(…)` で、そのクラスを除く |

ほかのときは、範囲を `service` だけに絞って起動するかを確かめ、少しずつ広げてください。

### メソッドを呼べない

| 症状 | 原因と直し方 |
| :--- | :--- |
| `METHOD_AMBIGUOUS` | 同じ名前のメソッドが複数ある。`find(String)` のように、引数の型まで書く |
| `BEAN_AMBIGUOUS` | 同じ型の Bean が複数ある。画面の「Bean」か、ファイルの `// @bean: 名前` で選ぶ |
| `ARGUMENT_MISMATCH` | 引数の数か型が合わない。メッセージに、どの引数かが出る |
| 前の行の続きとして読まれる、という注意が出る | 行の先頭が `(` や `[` のときは、前の行の終わりに `;` を付ける |
| 結果を表示できない(`LazyInitializationException` など) | 遅延読込みの関連を持つエンティティを返している。[1.8](#18-補足) を見る |

### スタブが効かない

| 症状 | 原因と直し方 |
| :--- | :--- |
| 「効かない見込みです」と出る | 続けて出る理由のとおり。`final`、`private`、`static` のメソッドには効かないので、それを呼んでいる Bean のメソッドに登録する。範囲に入っていないなら、アスペクトのポイントカットに加える。加えてあるのに出るなら、起動時のログに `is not eligible for getting processed by all BeanPostProcessors` がないかを見る。その Bean は、アスペクトより先に作られている |
| 「まだ動いていません」のまま | アスペクトの範囲に入っていないか、同じクラスの中から呼んでいる(`this.method()`)。呼出し元のメソッドに当てる。別のパッケージの親クラスから継承したメソッドなら、親クラスのパッケージも範囲に入れる |
| 「先に動くスタブが結果を返しています」と出る | 同じメソッドの、名前の順で前にあるスタブが、`proceed()` を返していない。前のスタブを直すか解除する。順を変えるなら、[名前を変える](#45-1つのメソッドに複数のスタブを当てる) |
| 「失敗しました」と出る | スクリプトに誤りがある。その下に出る理由を見て直す。理由は、対象アプリのログにも出る |
| 「結果は差し替えていません」と出る | 条件が合っていない。[括弧や `String(…)` を忘れていないか](#43-引数や戻り値の中身を読む)を確かめ、記録の内容で実際の引数を見る。更新だけを取り消すスタブでは、正常 |
| 「Java のメソッドは、値にできません」というエラーになる | 括弧を付けずに、値として使っている。`stock.name` ではなく `stock.name()` と書く |
| 「Java のオブジェクトは、{ ...値 } で写せません」というエラーになる | `copy(値, {name: "bob"})` のように、変える項目だけを書く([例](#結果の一部だけを変える)) |
| 解除しても、スタブの値が返り続ける。または、登録しても元の値が返る | `@Cacheable` のメソッドで、キャッシュがアスペクトの外側にあり、値を覚えている。アスペクトに `@Order(Ordered.HIGHEST_PRECEDENCE)` を付けると、キャッシュより先に動く。ただし、認可やトランザクションよりも先に動くようになる([くわしく](architecture.md#37-spring-securityspring-data-jpadevtools-との組合せ)) |
| いつの間にか消えた | 対象アプリが再起動した(DevTools の自動の再起動も含む)。画面を開いたままなら、「登録し直す」を押す。「まとめて保存」でファイルに残し、[起動時に登録](#16-起動時にスタブを登録する)する |

### 記録を使いこなせない

| 症状 | 原因と直し方 |
| :--- | :--- |
| 記録が1件も出ない | アスペクトがないか、範囲に入っていない。記録を始める前に送ったリクエストも残らない |
| CLI で「比べる相手の記録がありません」 | 記録を始めていないか、同じリクエストの成功と、その後の失敗がそろっていない。`record status` と `record list` で確かめる |
| 候補のスタブを当てても、同じ場所で失敗する | 記録と同じ値を作れていない。スクリプトの注意を確かめて書き足すか、[更新を取り消すスタブ](#更新だけを取り消す)を使う |
| 候補が大まかすぎる(サービスのメソッドしか出ない) | 末端(リポジトリや外部サービスのクライアント)を、アスペクトの範囲に入れる |
| 2回目の失敗で、違いも候補も出ない | 「比べられなかったところ」に出ているメソッドの戻り値を確かめる。何も出ていなければ、アスペクトの範囲の外か、別のスレッドで失敗している |
| 作ったスタブを当てると、後の処理が null で失敗する | 元の処理が、引数のオブジェクトに採番した ID などを入れている。スクリプトの注意に出る項目を、`arg0.setId(…)` のように自分で入れてから返す |
| 作った日には効いたのに、翌日から効かない | 今日の日付が条件に入っている。スクリプトの条件から、日付の行を外す |
| `SCRIPT_UNAVAILABLE` | 記録した値からは作れない(大きすぎる、ストリームなど)。手で書く |
| 値が `***(…)` になっていて、中身が分からない | 秘密の値として隠している。[記録に残る値](#記録に残る値)を見る |

### 更新の取消しがうまくいかない

| 症状 | 原因と直し方 |
| :--- | :--- |
| `UnexpectedRollbackException` | 外側に別のトランザクションがある。最も外側の `@Transactional` のメソッドに登録する |
| `NoTransactionException` | スタブが、トランザクションの外で動いている。「更新を取り消す場所」からスクリプトを入れ直す |
| 成功するが、2回目は決済や外部の API で失敗する | データベースの外への作用は取り消せない。その処理を、別のスタブで差し替える |

## さらに詳しく

- [構成と振る舞い](architecture.md): 型の変換の規則、記録と比較のしくみと限界、フレームワークとの組合せ
- [HTTP API](api.md): 自分のツールから使うとき
