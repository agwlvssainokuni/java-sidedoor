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

package cherry.sidedoor.value;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ValueSnapshot.Scalar;

/**
 * パスワードなどの秘密の値を見分け、記録には、値の代わりに {@code ***(a1b2c3)} の形の印を残す。
 *
 * <p>印は、値と、起動のたびに変わる鍵から作る。同じ値かどうかは比べられるが、印から値を探し当てることはできない。
 *
 * <p>引数や項目の名前で見分ける。どの名前も当てはまらないのに、メソッドやクラスの名前が当てはまるときは、文字列をすべて隠す。
 * パスワードのハッシュ値と署名付きのトークンは、名前によらず、値の形でも見分ける。
 */
public final class SecretMask {

    /** 設定がないときに、秘密の値とみなす名前。 */
    public static final List<String> DEFAULT_NAMES = List.of("password", "passwd", "pwd", "passphrase", "secret");

    /** 何も隠さないもの。 */
    public static final SecretMask NONE = new SecretMask(List.of());

    private static final String ALGORITHM = "HmacSHA256";

    /** 印に使うバイト数。1つのリクエストを見比べる分には、違う値が同じ印になることは、まずない。 */
    private static final int MARK_BYTES = 3;

    /** パスワードのハッシュ値と、{@code {noop}} などの接頭辞の付いたもの。それに、持っているだけで使える、署名付きのトークン(JWT)。 */
    private static final Pattern ENCODED = Pattern.compile(
            "(?i:\\{(?:noop|bcrypt|argon2|pbkdf2|scrypt|ldap|md[45]|s?sha(?:-?\\d+)?)(?:@\\w+)?\\})[^\\s\"',)]+"
                    + "|\\$2[abxy]?\\$\\d\\d\\$[./A-Za-z0-9]{53}"
                    + "|\\$(?:argon2(?:id|i|d)|5|6|y)\\$[\\w=,$+/.-]{20,}"
                    + "|\\beyJ[\\w-]{5,}\\.eyJ[\\w-]{5,}\\.[\\w-]*");

    /** 秘密でない値だと分かる名前。メソッドやクラスの名前だけから隠すときに除く。 */
    private static final Pattern KNOWN = Pattern.compile("mail|user|login|account|name|id$|ip$");

    private static final Pattern PARAMETER = Pattern.compile("([^=&;]+)=([^&;]+)");

    private final List<String> names;

    private final List<String> normalized;

    private final SecretKeySpec key;

    private final ClassValue<List<Scope>> fields = fieldScopes(false);

    private final ClassValue<List<Scope>> secretFields = fieldScopes(true);

    /** 値を隠す範囲。 */
    enum Scope {

        /** 値の形から、秘密の値と分かるもの。 */
        SHAPE,

        /** 文字列。ほかの値やオブジェクトの項目には及ばない。 */
        TEXT,

        /** 文字列と、オブジェクトの文字列の項目。 */
        TEXT_AND_FIELDS,

        /** null・空・0・真偽値・列挙型のほかの、1つの値のすべてと、オブジェクトの文字列の項目。 */
        ANY
    }

    /** @param names 秘密の値とみなす名前。含んでいればよく、大文字と小文字、区切りの記号の違いは見ない。空なら、何も隠さない */
    public SecretMask(Collection<String> names) {
        this.names = List.copyOf(names);
        this.normalized = names.stream().map(SecretMask::normalize).toList();
        if (normalized.contains("")) {
            throw new IllegalArgumentException("秘密の値とみなす名前に、文字も数字も含まないものがあります: " + this.names);
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        this.key = new SecretKeySpec(random, ALGORITHM);
    }

    public List<String> names() {
        return names;
    }

    private static String normalize(String name) {
        return name.chars().filter(Character::isLetterOrDigit).mapToObj(Character::toString)
                .collect(Collectors.joining()).toLowerCase(Locale.ROOT);
    }

    private boolean matches(String name) {
        String target = normalize(name);
        return normalized.stream().anyMatch(target::contains);
    }

    /**
     * 引数ごとの、隠す範囲。
     *
     * @param className 呼び出したクラス
     * @param method 呼び出したメソッドの表記
     * @param parameters 引数の名前。分からなければ null
     */
    List<Scope> argumentScopes(String className, String method, String @Nullable [] parameters, @Nullable Object[] arguments) {
        List<String> known = parameters == null || parameters.length != arguments.length
                ? Stream.generate(() -> "").limit(arguments.length).toList() : List.of(parameters);
        return scopes(known, matches(className, method) && Stream.of(arguments).noneMatch(this::holdsSecret),
                Scope.TEXT_AND_FIELDS);
    }

    /** 秘密の値が、その中にあると分かるオブジェクトか。 */
    private boolean holdsSecret(@Nullable Object argument) {
        return argument != null && ObjectFields.isObject(argument)
                && !fields.get(argument.getClass()).stream().allMatch(scope -> scope == Scope.SHAPE);
    }

    /** 戻り値の、隠す範囲。 */
    Scope resultScope(String className, String method) {
        return matches(className, method) ? Scope.TEXT : Scope.SHAPE;
    }

    private boolean matches(String className, String method) {
        int end = method.indexOf('(');
        return matches(className.substring(className.lastIndexOf('.') + 1)) || matches(end < 0 ? method : method.substring(0, end));
    }

    /**
     * 項目ごとの、隠す範囲。
     *
     * @param scope オブジェクトそのものの範囲
     * @return {@link ObjectFields#fields} と同じ順
     */
    List<Scope> fieldScopes(Class<?> type, Scope scope) {
        return (scope == Scope.TEXT_AND_FIELDS || scope == Scope.ANY ? secretFields : fields).get(type);
    }

    private ClassValue<List<Scope>> fieldScopes(boolean secret) {
        return new ClassValue<>() {
            @Override
            protected List<Scope> computeValue(Class<?> type) {
                return scopes(ObjectFields.of(type).fields().stream().map(Field::getName).toList(),
                        secret || matches(TypeNames.of(type)), Scope.TEXT);
            }
        };
    }

    /**
     * @param secret 名前の持ち主が、秘密の値を扱うものか
     * @param unknown 名前からは秘密の値かどうかが分からないときの範囲
     */
    private List<Scope> scopes(List<String> names, boolean secret, Scope unknown) {
        boolean found = names.stream().anyMatch(this::matches);
        return names.stream().map(name -> matches(name) ? Scope.ANY
                : secret && !found && !KNOWN.matcher(normalize(name)).find() ? unknown : Scope.SHAPE).toList();
    }

    /** マップの値の、隠す範囲。 */
    Scope entryScope(@Nullable Object key, Scope map) {
        return key instanceof String name && matches(name) ? Scope.ANY : map;
    }

    /**
     * 隠す値なら、代わりに残す印。1つの値と、それを1つだけ包んだオブジェクトだけを調べる。
     *
     * @return 隠さなければ null
     */
    @Nullable String mark(Object value, Scope scope) throws IllegalAccessException {
        if (names.isEmpty()) {
            return null;
        }
        Object single = value;
        Scope effective = scope;
        if (ObjectFields.isWrapper(value)) {
            Class<?> type = value.getClass();
            single = ObjectFields.of(type).fields().getFirst().get(value);
            if (scope != Scope.ANY) {
                // 項目の名前から分かるとき(ANY)は、項目を書くときに、そこだけを隠す。
                boolean text = (scope == Scope.SHAPE ? fields : secretFields).get(type).getFirst() == Scope.TEXT;
                effective = text ? Scope.TEXT : Scope.SHAPE;
            }
        }
        String text = single == null || isHarmless(single) ? null : text(single);
        return text != null && (effective == Scope.ANY || (effective != Scope.SHAPE && isText(single))
                || isEncoded(text)) ? mark(text) : null;
    }

    private static boolean isHarmless(Object value) {
        return value instanceof Boolean || value instanceof AtomicBoolean || value instanceof Enum
                || value instanceof Class || JdkValues.isAbsent(value);
    }

    private static boolean isText(@Nullable Object value) {
        return value instanceof String || value instanceof StringBuilder || value instanceof char[]
                || value instanceof byte[];
    }

    /** 1つの値の文字列。ほかのものなら null。 */
    private static @Nullable String text(Object value) {
        return switch (value) {
            case StringBuilder builder -> builder.toString();
            case char[] characters -> new String(characters);
            default -> {
                Scalar scalar = JdkValues.scalar(value);
                yield scalar == null ? JdkValues.text(value) : scalar.text();
            }
        };
    }

    /** 長い文字列の後ろのほうは調べない。そこにあるハッシュ値は、要約にも写しにも残らない。 */
    private static boolean isEncoded(String text) {
        return ENCODED.matcher(text.substring(0, Math.min(text.length(), SnapshotReader.MAX_STRING))).find();
    }

    /** 文の中の、形で見分けられるものを隠す。 */
    String maskText(String text) {
        return names.isEmpty() ? text : ENCODED.matcher(text).replaceAll(match -> mark(match.group()));
    }

    /** クエリを含むパスの、クエリの値を隠す。 */
    String maskQuery(String path) {
        int query = path.indexOf('?');
        if (names.isEmpty() || query < 0) {
            return path;
        }
        return path.substring(0, query + 1) + PARAMETER.matcher(path.substring(query + 1)).replaceAll(match ->
                matches(match.group(1)) ? "$1=" + mark(match.group(2)) : "$0");
    }

    /** 正規表現の置き換えの文字列として、特別な意味を持つ文字は含まない。 */
    private String mark(String secret) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            byte[] hash = mac.doFinal(secret.getBytes(StandardCharsets.UTF_8));
            return "***(" + HexFormat.of().formatHex(hash, 0, MARK_BYTES) + ")";
        } catch (GeneralSecurityException e) {
            // 比べられなくなるだけで、値は隠す。
            return "***";
        }
    }
}
