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

package cherry.sidedoor.script;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.jspecify.annotations.Nullable;

/** スクリプトの値を Java の値にする。 */
final class ScriptValues {

    private static final Source CLASSIFIER = Source.create("js",
            "Function.prototype.call.bind(Object.prototype.toString)");

    /** 値の種類を {@code [object Set]} のような文字列で返す関数。スクリプトに変更されないよう、評価の前に得る。 */
    private final Value classifier;

    ScriptValues(Context context) {
        this.classifier = context.eval(CLASSIFIER);
    }

    static boolean isUndefined(Value value) {
        return value.isNull() && !value.isHostObject() && value.toString().equals("undefined");
    }

    /**
     * スクリプトの中で区別できない、同じ値か。オブジェクトは、中身が等しくても、同一でなければ違うものとする。数値や文字列には
     * 同一性がないので、値で比べる。
     */
    boolean isSame(Value value, Value other) {
        if (isScalar(value) && isScalar(other)) {
            return Objects.equals(toJava(value), toJava(other));
        }
        return value.equals(other);
    }

    private static boolean isScalar(Value value) {
        return !value.isHostObject() && (value.isBoolean() || value.isString() || value.isNumber());
    }

    @Nullable Object toJava(Value value) {
        return toJava(value, new HashSet<>());
    }

    /** @param ancestors 変換中の配列・オブジェクト。循環参照を見つけるために使う */
    private @Nullable Object toJava(Value value, Set<Value> ancestors) {
        if (value.isNull()) {
            return null;
        }
        if (value.isHostObject()) {
            if (isJavaMethod(value)) {
                String method = value.toString();
                throw new ScriptException("Java のメソッドは、値にできません: %s。%s() のように、括弧を付けて呼び出してください"
                        .formatted(method, method.substring(method.lastIndexOf('.') + 1)), null);
            }
            return value.asHostObject();
        }
        if (value.isProxyObject()) {
            Object proxy = value.asProxyObject();
            if (proxy instanceof ProceedFunction) {
                throw new ScriptException("proceed は関数なので、値にできません。proceed() と書いて呼び出してください", null);
            }
            if (proxy instanceof MakeFunction) {
                throw new ScriptException("make は関数なので、値にできません。make(\"クラス名\", {…}) と書いて呼び出してください", null);
            }
            return proxy;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isString()) {
            return value.asString();
        }
        if (value.isNumber()) {
            return toNumber(value);
        }
        if (value.isInstant()) {
            return value.asInstant();
        }
        if (!ancestors.add(value)) {
            throw new ScriptException("循環参照を含む値は Java の値にできません", null);
        }
        try {
            if (value.hasArrayElements()) {
                return arrayToList(value, ancestors);
            }
            return switch (classifier.execute(value).asString()) {
                case "[object Set]" -> setToList(value, ancestors);
                case "[object Map]" -> mapToMap(value, ancestors);
                case "[object Object]" -> objectToMap(value, ancestors);
                // 関数、Error、Promise、不正な Date など。空の Map にすると、書き間違いに気付けない。
                default -> throw new ScriptException("対応する Java の値がありません: " + value, null);
            };
        } finally {
            ancestors.remove(value);
        }
    }

    /** Java のオブジェクトやクラスから、呼び出さずに取り出したメソッドか。オブジェクトとみなされるのに、Java の値がない。 */
    private static boolean isJavaMethod(Value value) {
        try {
            return value.isHostObject() && value.canExecute() && value.asHostObject() == null;
        } catch (UnsupportedOperationException e) {
            return true;
        }
    }

    private static Number toNumber(Value value) {
        if (value.fitsInInt()) {
            return value.asInt();
        }
        if (value.fitsInLong()) {
            return value.asLong();
        }
        if (value.fitsInBigInteger()) {
            BigInteger integer = value.asBigInteger();
            return integer.bitLength() < Long.SIZE ? (Number) integer.longValueExact() : integer;
        }
        return value.asDouble();
    }

    private List<@Nullable Object> arrayToList(Value value, Set<Value> ancestors) {
        List<@Nullable Object> list = new ArrayList<>();
        for (long i = 0; i < value.getArraySize(); i++) {
            list.add(toJava(value.getArrayElement(i), ancestors));
        }
        return list;
    }

    private List<@Nullable Object> setToList(Value value, Set<Value> ancestors) {
        List<@Nullable Object> list = new ArrayList<>();
        Value elements = value.getIterator();
        while (elements.hasIteratorNextElement()) {
            list.add(toJava(elements.getIteratorNextElement(), ancestors));
        }
        return list;
    }

    private Map<@Nullable Object, @Nullable Object> mapToMap(Value value, Set<Value> ancestors) {
        Map<@Nullable Object, @Nullable Object> map = new LinkedHashMap<>();
        Value entries = value.getHashEntriesIterator();
        while (entries.hasIteratorNextElement()) {
            Value entry = entries.getIteratorNextElement();
            map.put(toJava(entry.getArrayElement(0), ancestors), toJava(entry.getArrayElement(1), ancestors));
        }
        return map;
    }

    private Map<String, @Nullable Object> objectToMap(Value value, Set<Value> ancestors) {
        // Java のオブジェクトを { ...値 } で写すと、値ではなく、hashCode を含むすべてのメソッドが入る。
        if (value.hasMember("hashCode") && isJavaMethod(value.getMember("hashCode"))) {
            throw new ScriptException(
                    "Java のオブジェクトは、{ ...値 } で写せません。{name: 値.name()} のように、項目を1つずつ書いてください", null);
        }
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        for (String key : value.getMemberKeys()) {
            map.put(key, toJava(value.getMember(key), ancestors));
        }
        return map;
    }
}
