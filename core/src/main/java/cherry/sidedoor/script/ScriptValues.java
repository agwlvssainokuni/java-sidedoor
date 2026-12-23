package cherry.sidedoor.script;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.graalvm.polyglot.Value;
import org.jspecify.annotations.Nullable;

/** スクリプトの値を Java の値にする。 */
final class ScriptValues {

    private ScriptValues() {
    }

    static boolean isUndefined(Value value) {
        return value.isNull() && !value.isHostObject() && value.toString().equals("undefined");
    }

    static @Nullable Object toJava(Value value) {
        return toJava(value, new HashSet<>());
    }

    /** @param ancestors 変換中の配列・オブジェクト。循環参照を見つけるために使う */
    private static @Nullable Object toJava(Value value, Set<Value> ancestors) {
        if (value.isNull()) {
            return null;
        }
        if (value.isHostObject()) {
            return value.asHostObject();
        }
        if (value.isProxyObject()) {
            return value.asProxyObject();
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
        if (!value.hasMembers()) {
            throw new ScriptException("Java の値にできません: " + value, null);
        }
        if (!ancestors.add(value)) {
            throw new ScriptException("循環参照を含む値は Java の値にできません", null);
        }
        try {
            if (value.hasArrayElements()) {
                return toList(value, ancestors);
            }
            return value.hasHashEntries() ? hashToMap(value, ancestors) : objectToMap(value, ancestors);
        } finally {
            ancestors.remove(value);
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

    private static List<@Nullable Object> toList(Value value, Set<Value> ancestors) {
        List<@Nullable Object> list = new ArrayList<>();
        for (long i = 0; i < value.getArraySize(); i++) {
            list.add(toJava(value.getArrayElement(i), ancestors));
        }
        return list;
    }

    private static Map<@Nullable Object, @Nullable Object> hashToMap(Value value, Set<Value> ancestors) {
        Map<@Nullable Object, @Nullable Object> map = new LinkedHashMap<>();
        Value entries = value.getHashEntriesIterator();
        while (entries.hasIteratorNextElement()) {
            Value entry = entries.getIteratorNextElement();
            map.put(toJava(entry.getArrayElement(0), ancestors), toJava(entry.getArrayElement(1), ancestors));
        }
        return map;
    }

    private static Map<String, @Nullable Object> objectToMap(Value value, Set<Value> ancestors) {
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        for (String key : value.getMemberKeys()) {
            map.put(key, toJava(value.getMember(key), ancestors));
        }
        return map;
    }
}
