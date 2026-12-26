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

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.SecretMask.Scope;
import cherry.sidedoor.value.SnapshotReader.Digests;

/** 1つのリクエストの引数、戻り値、例外を、呼び出したその場で残す。写しの大きさを数え、上限を超えるものは写さない。 */
public final class ValueCapture {

    /** 1つの戻り値の写しの、大きさの上限。 */
    private static final int MAX_RESULT = 2_000;

    /** 1つの引数の写しの、大きさの上限。項目の中をたどらないので、{@link #MAX_RESULT} より小さくてよい。 */
    static final int MAX_ARGUMENT = 1_000;

    /** リクエストの全体で残す写しの、大きさの上限。戻り値と引数を、別々に数える。 */
    private static final int MAX_SNAPSHOTS = 20_000;

    /** 1つの値の目印のために調べる、値の数の上限。 */
    private static final int MAX_DIGEST = 50_000;

    /** リクエストの全体で、目印のために調べる、値の数の上限。 */
    private static final int MAX_DIGESTS = 100_000;

    /** {@link #MAX_DIGESTS} を超えても、小さな値なら比べられるようにする。 */
    private static final int MIN_DIGEST = 100;

    /** 残した値。 */
    public record Captured(ValueSummary summary, ValueSnapshot snapshot) {
    }

    private final SecretMask mask;

    /** 目印のために調べた、値の数。 */
    private int digested;

    private final Snapshots results = new Snapshots(MAX_RESULT, this::digest);

    /** 引数の写しのために、戻り値を写せなくならないようにする。 */
    private final Snapshots arguments = new Snapshots(MAX_ARGUMENT, null);

    private final Snapshots contents = new Snapshots(MAX_ARGUMENT, null);

    /** 残した写しの大きさを数え、上限を超えるものを写さない。 */
    private final class Snapshots {

        /** 1つの写しの上限。 */
        private final int limit;

        private final @Nullable Digests digests;

        /** 残した写しの大きさ。 */
        private int size;

        Snapshots(int limit, @Nullable Digests digests) {
            this.limit = limit;
            this.digests = digests;
        }

        ValueSnapshot take(Function<SnapshotReader, ValueSnapshot> read) {
            SnapshotReader reader = new SnapshotReader(mask, Math.min(limit, MAX_SNAPSHOTS - size), digests);
            ValueSnapshot snapshot = read.apply(reader);
            if (!(snapshot instanceof ValueSnapshot.Omitted)) {
                size += reader.size();
            }
            return snapshot;
        }
    }

    public ValueCapture(SecretMask mask) {
        this.mask = mask;
    }

    /** 写しを残さない値の目印を作る。上限までに読み終わらないか、中身を見られない部分があれば null。 */
    private @Nullable ValueDigest digest(Object value, Scope scope, Set<Object> ancestors) {
        int limit = Math.max(MIN_DIGEST, Math.min(MAX_DIGEST, MAX_DIGESTS - digested));
        SnapshotReader reader = SnapshotReader.forDigest(mask, limit, ancestors);
        ValueDigest digest = ValueDigest.of(reader.read(value, scope));
        digested += limit - (int) reader.effort();
        return digest;
    }

    /**
     * クエリを含むパスの、秘密の値を隠す。
     *
     * @param limit 残す長さ
     */
    public String request(String request, int limit) {
        return SummaryWriter.limit(mask.maskQuery(request), limit);
    }

    /**
     * 引数を残す。
     *
     * @param className 呼び出したクラス
     * @param method 呼び出したメソッドの表記
     * @param parameters 引数の名前。分からなければ null
     */
    public CapturedArguments arguments(String className, String method, String @Nullable [] parameters,
            @Nullable Object[] values) {
        List<Scope> scopes = mask.argumentScopes(className, method, parameters, values);
        return new CapturedArguments(mask, values, scopes, IntStream.range(0, values.length)
                .mapToObj(i -> new Captured(ValueSummary.of(values[i], mask, scopes.get(i)),
                        arguments.take(reader -> reader.readArgument(values[i], scopes.get(i)))))
                .toList());
    }

    /** 引数の、内側のオブジェクトと並びの中までの写し。リクエストの内容を見分ける目印を作るためのもので、残さない。 */
    public List<ValueSnapshot> contents(CapturedArguments arguments) {
        return arguments.reread((value, scope) -> contents.take(reader -> reader.read(value, scope)));
    }

    /** 戻り値を残す。 */
    public Captured result(String className, String method, @Nullable Object value) {
        Scope scope = mask.resultScope(className, method);
        return new Captured(ValueSummary.of(value, mask, scope), results.take(reader -> reader.read(value, scope)));
    }

    /** 例外の型とメッセージを残す。 */
    public ThrownException thrown(Throwable thrown) {
        return ThrownException.of(thrown, mask);
    }

    /** 例外の、メッセージのほかの内容を写す。 */
    public ValueSnapshot contentsOf(Throwable thrown) {
        return results.take(reader -> reader.readThrown(thrown));
    }

    /** 残した写しの大きさ。 */
    public int size() {
        return results.size + arguments.size;
    }
}
