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

package cherry.sidedoor.record;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.value.SecretMask;

/**
 * リクエストごとに、横取り点を通った呼出しを記録する。複数のスレッドから同時に使える。
 *
 * <p>既定では記録しない。記録は新しいものから一定の件数だけを保持し、再起動で消える。
 */
public class CallRecorder {

    /** 保持する記録の件数の上限。 */
    public static final int MAX_RECORDS = 100;

    /** すべての記録を合わせた、値の写しの大きさの上限。 */
    private static final long MAX_SNAPSHOTS = 500_000;

    private final SecretMask mask;

    private volatile boolean enabled;

    /** 記録の対象のリクエストを処理しているスレッドの数。0 なら、スレッドごとの値を調べるまでもなく、記録しない。 */
    private final AtomicInteger bindings = new AtomicInteger();

    @SuppressWarnings("ThreadLocalUsage") // 1つの JVM で複数のアプリが動くとき、ほかのアプリの記録に混ざらないようにする。
    private final ThreadLocal<@Nullable RequestRecording> current = new ThreadLocal<>();

    /** 番号の順の記録。 */
    private final TreeMap<Long, RequestRecord> records = new TreeMap<>();

    private long lastId;

    /** 最後にすべて消した時点の {@link #lastId}。消していなければ、始まりの値。 */
    private long clearedId;

    public CallRecorder() {
        this(new SecretMask(SecretMask.DEFAULT_NAMES));
    }

    public CallRecorder(SecretMask mask) {
        this(mask, Instant.now());
    }

    /** @param startedAt 前に動いていたときの記録と、{@code id} が重ならないようにするための時刻 */
    CallRecorder(SecretMask mask, Instant startedAt) {
        this.mask = mask;
        this.lastId = startedAt.getEpochSecond() * RequestRecord.NUMBERS;
        this.clearedId = lastId;
    }

    /** 値を隠す、引数や項目の名前。 */
    public List<String> maskedNames() {
        return mask.names();
    }

    /** 記録しているか。 */
    public boolean isEnabled() {
        return enabled;
    }

    /** 記録を始める、または止める。止めても、処理中のリクエストは終わりまで記録する。 */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * リクエストの記録を始める。
     *
     * @param request HTTP メソッドと、クエリを含むパス
     */
    public RequestRecording start(String request) {
        return new RequestRecording(request, mask);
    }

    /** スレッドを、処理しているリクエストから離す。 */
    public interface Binding extends AutoCloseable {

        @Override
        void close();
    }

    /** これから離すまでに今のスレッドで行われる呼出しを、指定したリクエストの記録に加える。 */
    public Binding bind(RequestRecording recording) {
        RequestRecording previous = current.get();
        current.set(recording);
        bindings.incrementAndGet();
        return () -> {
            bindings.decrementAndGet();
            if (previous == null) {
                current.remove();
            } else {
                current.set(previous);
            }
        };
    }

    /** 今のスレッドが処理しているリクエストの記録。記録の対象でなければ null。 */
    public @Nullable RequestRecording current() {
        return bindings.get() == 0 ? null : current.get();
    }

    /**
     * 終わったリクエストの記録を保持する。
     *
     * <p>エラー画面への転送のように、終わった後に処理が続くリクエストでは、終わるたびに呼ぶ。2回目からは、その間に消されて
     * いなければ、置き換える。
     */
    public void finish(RequestRecording recording, int status) {
        synchronized (records) {
            boolean first = recording.id == 0;
            RequestRecord record = recording.toRecord(first ? lastId + 1 : recording.id, status);
            if (record.calls().isEmpty()) {
                return;
            }
            if (!first) {
                if (records.replace(record.id(), record) != null) {
                    dropOldSnapshots();
                }
                return;
            }
            lastId = record.id();
            recording.id = record.id();
            records.put(record.id(), record);
            if (records.size() > MAX_RECORDS) {
                records.pollFirstEntry();
            }
            dropOldSnapshots();
        }
    }

    /** 上限を超えた分だけ、古い記録から写しを消す。記録そのものは残す。 */
    private void dropOldSnapshots() {
        long excess = records.values().stream().mapToLong(RequestRecord::snapshotSize).sum() - MAX_SNAPSHOTS;
        for (Map.Entry<Long, RequestRecord> entry : records.entrySet()) {
            if (excess <= 0) {
                return;
            }
            excess -= entry.getValue().snapshotSize();
            entry.setValue(entry.getValue().withoutSnapshots());
        }
    }

    /** 保持している記録を、新しい順に返す。 */
    public List<RequestRecord> records() {
        synchronized (records) {
            return List.copyOf(records.descendingMap().values());
        }
    }

    /**
     * 記録を得る。なければ null。
     *
     * @param id 記録の {@code id} か、その番号。番号なら、いま動いているアプリの、最も新しいもの
     */
    public @Nullable RequestRecord find(long id) {
        synchronized (records) {
            return records.get(resolve(id));
        }
    }

    /** 人には番号だけを見せるので、番号でも指定できるようにする。 */
    private long resolve(long id) {
        return id < RequestRecord.NUMBERS ? lastId - Math.floorMod(lastId - id, RequestRecord.NUMBERS) : id;
    }

    /**
     * 記録をすべて消す。
     *
     * @return 消した件数
     */
    public int clear() {
        synchronized (records) {
            int count = records.size();
            records.clear();
            clearedId = lastId;
            return count;
        }
    }

    /**
     * 新しい記録に押し出されて消えた記録か。
     *
     * <p>すべて消した時点までの記録は、消したものか押し出されたものかを区別できないので、false を返す。前に動いていたときの記録も同じ。
     */
    public boolean isPushedOut(long id) {
        synchronized (records) {
            long resolved = resolve(id);
            return clearedId < resolved && resolved <= lastId && !records.containsKey(resolved);
        }
    }
}
