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

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.CRC32;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Null;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/**
 * 中身が同じかどうかだけを比べるための、値の目印。写しを捨てた値に残す。写しからも同じものを作れるので、片方だけに写しがあっても
 * 比べられる。
 *
 * <p>ハッシュ値は短いが、比べる2つは決まっていて、多くの値の中から同じものを探すわけではないので足りる。
 *
 * @param all すべての中身のハッシュ値
 * @param stable 毎回変わりそうな値を除いた、中身のハッシュ値
 * @param unloaded 中身を見なかった、遅延読込みの関連などの場所のハッシュ値。なければ 0。違えば、中身が違うとは言い切れない
 */
record ValueDigest(int all, int stable, int unloaded) {

    /** 遅延読込みの関連など、見なかったもの。 */
    static final ValueDigest UNLOADED = new ValueDigest(0, 0, 1);

    private static final int MARK_LENGTH = 6;

    /** 写しから作る。中身の分からない部分があれば null。 */
    static @Nullable ValueDigest of(ValueSnapshot value) {
        return switch (value) {
            case Null() -> of("null");
            case Scalar scalar -> of(scalar);
            case OptionalValue(var type, var content) ->
                combine(type.getName(), content == null ? Stream.empty() : Stream.of(of(content)), true);
            // 集合とマップの並ぶ順は、値が同じでも変わることがあるので見ない。
            case Items items ->
                combine(items.isSet() ? "Set" : "List", items.items().stream().map(ValueDigest::of), !items.isSet());
            case Entries entries -> combine("Map", entries.entries().stream()
                    .map(entry -> combine("", Stream.of(of(entry.key()), of(entry.value())), true)), false);
            case Fields(var type, var values) ->
                combine(type.getName() + values.keySet(), values.values().stream().map(ValueDigest::of), true);
            case Omitted omitted when omitted.digest() != null -> omitted.digest();
            case Omitted omitted when omitted.mark() != null ->
                new ValueDigest(hash(omitted.mark()), hash(Omitted.SECRET), 0);
            case Omitted omitted -> omitted.isCircular() ? of(omitted.reason()) : null;
        };
    }

    private static ValueDigest of(String text) {
        int hash = hash(text);
        return new ValueDigest(hash, hash, 0);
    }

    /** 毎回変わりそうな値は、{@link VolatileValues#varies} が見る、型と長さだけを {@link #stable} に使う。 */
    private static ValueDigest of(Scalar scalar) {
        String type = scalar.type().getName();
        int all = hash(type + ":" + scalar.text());
        int stable = VolatileValues.isPointInTime(scalar) ? hash(type)
                : VolatileValues.isRandom(scalar) ? hash(type + "/" + scalar.text().length()) : all;
        return new ValueDigest(all, stable, 0);
    }

    private static @Nullable ValueDigest combine(String kind, Stream<@Nullable ValueDigest> parts, boolean ordered) {
        List<ValueDigest> digests = new ArrayList<>();
        for (ValueDigest part : parts.toList()) {
            if (part == null) {
                return null;
            }
            digests.add(part);
        }
        boolean loaded = digests.stream().allMatch(digest -> digest.unloaded == 0);
        return new ValueDigest(hash(kind, digests.stream().mapToInt(ValueDigest::all), ordered),
                hash(kind, digests.stream().mapToInt(ValueDigest::stable), ordered),
                loaded ? 0 : hash(kind, digests.stream().mapToInt(ValueDigest::unloaded), ordered));
    }

    private static int hash(String kind, IntStream parts, boolean ordered) {
        int[] hashes = (ordered ? parts : parts.sorted()).toArray();
        ByteBuffer buffer = ByteBuffer.allocate(Integer.BYTES * (1 + hashes.length)).putInt(hash(kind));
        for (int hash : hashes) {
            buffer.putInt(hash);
        }
        return hash(buffer.array());
    }

    private static int hash(String text) {
        return hash(text.getBytes(StandardCharsets.UTF_8));
    }

    private static int hash(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return (int) crc.getValue();
    }

    /** 中身が違うと言い切れるか。 */
    boolean differsFrom(ValueDigest other) {
        return all != other.all && unloaded == other.unloaded;
    }

    /** 毎回変わりそうな値だけが違うか。 */
    boolean variesFrom(ValueDigest other) {
        return differsFrom(other) && stable == other.stable;
    }

    /** 人が見比べるための、短い印。 */
    String mark() {
        return "(" + HexFormat.of().toHexDigits(all).substring(0, MARK_LENGTH) + ")";
    }
}
