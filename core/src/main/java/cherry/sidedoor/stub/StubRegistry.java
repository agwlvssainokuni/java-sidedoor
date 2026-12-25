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

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;

/** スタブを保持する。複数のスレッドから同時に使える。 */
public class StubRegistry {

    private record Key(Class<?> type, String method) {
    }

    private final ClassResolver classResolver;

    private final ScriptEvaluator scriptEvaluator;

    private final Map<Key, Stub> stubs = new ConcurrentHashMap<>();

    public StubRegistry(ClassResolver classResolver, ScriptEvaluator scriptEvaluator) {
        this.classResolver = classResolver;
        this.scriptEvaluator = scriptEvaluator;
    }

    /** スタブを登録する。登録済みなら上書きする。 */
    public Stub register(String className, String method, @Nullable String script) {
        Class<?> type = classResolver.resolve(className);
        Method resolved = MethodResolver.resolve(type, method);
        if (script == null || script.isBlank()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "スクリプトがありません");
        }
        try {
            scriptEvaluator.checkSyntax(script);
        } catch (ScriptException e) {
            throw new SidedoorException(ErrorCode.SCRIPT_ERROR, String.valueOf(e.getMessage()), e.getCause());
        }
        Stub stub = new Stub(type, resolved, script);
        stubs.put(key(type, resolved), stub);
        return stub;
    }

    /** スタブを得る。未登録なら {@link ErrorCode#STUB_NOT_FOUND} とする。 */
    public Stub get(String className, String method) {
        Key key = key(className, method);
        Stub stub = stubs.get(key);
        if (stub == null) {
            throw new SidedoorException(ErrorCode.STUB_NOT_FOUND,
                    "スタブが登録されていません: %s#%s".formatted(key.type().getName(), key.method()));
        }
        return stub;
    }

    /** スタブを得る。未登録なら null。 */
    public @Nullable Stub find(String className, String method) {
        return stubs.get(key(className, method));
    }

    /** スタブを解除する。 */
    public boolean remove(String className, String method) {
        return stubs.remove(key(className, method)) != null;
    }

    /**
     * 登録済みのスタブを、クラス名、メソッドの順に返す。
     *
     * @param className 登録時のクラス名。null ならすべて
     */
    public List<Stub> list(@Nullable String className) {
        return stubs.values().stream()
                .filter(stub -> className == null || stub.className().equals(className))
                .sorted(Comparator.comparing(Stub::className).thenComparing(Stub::notation))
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
                .filter(stub -> stubs.remove(key(stub.type(), stub.method())) != null)
                .count();
    }

    /** 登録済みのスタブ。メソッドが横取りされるたびに調べるので、並べ替えない。 */
    Collection<Stub> all() {
        return stubs.values();
    }

    private Key key(String className, String method) {
        Class<?> type = classResolver.resolve(className);
        return key(type, MethodResolver.resolve(type, method));
    }

    private static Key key(Class<?> type, Method method) {
        return new Key(type, MethodNotation.canonical(method));
    }
}
