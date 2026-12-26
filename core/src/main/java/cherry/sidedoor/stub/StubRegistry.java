/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package cherry.sidedoor.stub;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;

/** スタブを保持する。複数のスレッドから同時に使える。1つのメソッドに、名前で区別して複数を登録できる。 */
public class StubRegistry {

    private static final int MAX_NAME = 100;

    /** ファイル名にもするので、OS によって使えない文字は認めない。 */
    private static final Pattern NAME = Pattern.compile("[^\\p{Cntrl}\\\\/:*?\"<>|]*+(?<![\\s.])");

    /** 同じメソッドのスタブを動かす順。名前の順とし、名前のないものは最後にする。 */
    static final Comparator<Stub> ORDER = Comparator.comparing((Stub stub) -> stub.name().isEmpty())
            .thenComparing(Stub::name);

    private record Key(Class<?> type, String method, String name) {
    }

    private final ClassResolver classResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final @Nullable StubReach reach;

    private final Map<Key, Stub> stubs = new ConcurrentHashMap<>();

    /** スタブが効くかどうかを調べないものを作る。 */
    public StubRegistry(ClassResolver classResolver, ScriptEvaluator scriptEvaluator) {
        this(classResolver, scriptEvaluator, null);
    }

    public StubRegistry(ClassResolver classResolver, ScriptEvaluator scriptEvaluator, @Nullable StubReach reach) {
        this.classResolver = classResolver;
        this.scriptEvaluator = scriptEvaluator;
        this.reach = reach;
    }

    /** 名前のないスタブを登録する。登録済みなら上書きする。 */
    public Stub register(String className, String method, @Nullable String script) {
        return register(className, method, null, script);
    }

    /**
     * スタブを登録する。同じ名前のものが登録済みなら上書きする。
     *
     * @param name 同じメソッドのほかのスタブと区別する名前。null か空文字なら、名前なし
     */
    public Stub register(String className, String method, @Nullable String name, @Nullable String script) {
        Class<?> type = classResolver.resolve(className);
        Method resolved = MethodResolver.resolve(type, method);
        if (script == null || script.isBlank()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "スクリプトがありません");
        }
        String checked = check(name);
        try {
            scriptEvaluator.checkSyntax(script);
        } catch (ScriptException e) {
            throw new SidedoorException(ErrorCode.SCRIPT_ERROR, String.valueOf(e.getMessage()), e.getCause());
        }
        Stub stub = new Stub(type, resolved, checked, script,
                reach == null ? null : reach.ineffective(type, resolved));
        stubs.put(key(type, resolved, checked), stub);
        return stub;
    }

    private static String check(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        if (name.indexOf('\uFFFD') >= 0) {
            // 読めなかった文字は、どれもこの文字になるので、違う名前が同じものになりうる。
            throw new SidedoorException(ErrorCode.INVALID_REQUEST,
                    "スタブの名前が文字化けしています: %s。文字コードの設定を UTF-8 にしてください".formatted(name));
        }
        if (name.length() > MAX_NAME || !name.equals(name.strip()) || !NAME.matcher(name).matches()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST,
                    "スタブの名前が正しくありません: %s(%d文字までで、\\ / : * ? \" < > | と改行は使えません。前後の空白と、終わりの . も使えません)"
                            .formatted(name, MAX_NAME));
        }
        return name;
    }

    /** 名前のないスタブを得る。未登録なら {@link ErrorCode#STUB_NOT_FOUND} とする。 */
    public Stub get(String className, String method) {
        return get(className, method, null);
    }

    /**
     * スタブを得る。未登録なら {@link ErrorCode#STUB_NOT_FOUND} とする。
     *
     * @param name null か空文字なら、名前のないもの
     */
    public Stub get(String className, String method, @Nullable String name) {
        Key key = key(className, method, name);
        Stub stub = stubs.get(key);
        if (stub == null) {
            throw new SidedoorException(ErrorCode.STUB_NOT_FOUND, "スタブが登録されていません: %s#%s"
                    .formatted(key.type().getName(), new StubFileName(key.method(), key.name())));
        }
        return stub;
    }

    /**
     * スタブを得る。未登録なら null。
     *
     * @param name null か空文字なら、名前のないもの
     */
    public @Nullable Stub find(String className, String method, @Nullable String name) {
        return stubs.get(key(className, method, name));
    }

    /** 名前のないスタブを解除する。 */
    public boolean remove(String className, String method) {
        return remove(className, method, null);
    }

    /**
     * スタブを解除する。
     *
     * @param name null か空文字なら、名前のないもの
     */
    public boolean remove(String className, String method, @Nullable String name) {
        return stubs.remove(key(className, method, name)) != null;
    }

    /**
     * 登録済みのスタブを、クラス名、メソッドの順に返す。同じメソッドのものは、動かす順にする。
     *
     * @param className 登録時のクラス名。null ならすべて
     */
    public List<Stub> list(@Nullable String className) {
        return stubs.values().stream()
                .filter(stub -> className == null || stub.className().equals(className))
                .sorted(Comparator.comparing(Stub::className).thenComparing(Stub::notation).thenComparing(ORDER))
                .toList();
    }

    /**
     * スタブを一括解除する。
     *
     * @param className 登録時のクラス名。null ならすべて
     * @return 解除した件数
     */
    public int clear(@Nullable String className) {
        return (int) list(className).stream()
                .filter(stub -> stubs.remove(key(stub.type(), stub.method(), stub.name())) != null)
                .count();
    }

    /** 登録済みのスタブ。メソッドが横取りされるたびに調べるので、並べ替えない。 */
    Collection<Stub> all() {
        return stubs.values();
    }

    private Key key(String className, String method, @Nullable String name) {
        Class<?> type = classResolver.resolve(className);
        return key(type, MethodResolver.resolve(type, method), name == null ? "" : name);
    }

    private static Key key(Class<?> type, Method method, String name) {
        return new Key(type, MethodNotation.canonical(method), name);
    }
}
