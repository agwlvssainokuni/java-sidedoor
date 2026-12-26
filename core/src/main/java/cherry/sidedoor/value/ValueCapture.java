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
import java.util.function.Function;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.SecretMask.Scope;

/** 1つのリクエストの引数、戻り値、例外を、呼び出したその場で残す。写しの大きさを数え、上限を超えるものは写さない。 */
public final class ValueCapture {

    /** 1つの戻り値の写しの、大きさの上限。 */
    private static final int MAX_RESULT = 2_000;

    /** 1つの引数の写しの、大きさの上限。項目の中をたどらないので、{@link #MAX_RESULT} より小さくてよい。 */
    private static final int MAX_ARGUMENT = 1_000;

    /** リクエストの全体で残す写しの、大きさの上限。戻り値と引数を、別々に数える。 */
    private static final int MAX_SNAPSHOTS = 20_000;

    /** 残した値。 */
    public record Captured(ValueSummary summary, ValueSnapshot snapshot) {
    }

    private final SecretMask mask;

    private final Snapshots results = new Snapshots(MAX_RESULT);

    /** 引数の写しのために、戻り値を写せなくならないようにする。 */
    private final Snapshots arguments = new Snapshots(MAX_ARGUMENT);

    /** 残した写しの大きさを数え、上限を超えるものを写さない。 */
    private final class Snapshots {

        /** 1つの写しの上限。 */
        private final int limit;

        /** 残した写しの大きさ。 */
        private int size;

        Snapshots(int limit) {
            this.limit = limit;
        }

        ValueSnapshot take(Function<SnapshotReader, ValueSnapshot> read) {
            SnapshotReader reader = new SnapshotReader(mask, Math.min(limit, MAX_SNAPSHOTS - size));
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
    public List<Captured> arguments(String className, String method, String @Nullable [] parameters,
            @Nullable Object[] values) {
        List<Scope> scopes = mask.argumentScopes(className, method, parameters, values);
        return IntStream.range(0, values.length)
                .mapToObj(i -> new Captured(ValueSummary.of(values[i], mask, scopes.get(i)),
                        arguments.take(reader -> reader.readArgument(values[i], scopes.get(i)))))
                .toList();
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
