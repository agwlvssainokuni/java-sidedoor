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

package cherry.sidedoor.generate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cherry.sidedoor.value.ValueSnapshot;
import cherry.sidedoor.value.ValueSnapshot.Entries;
import cherry.sidedoor.value.ValueSnapshot.Entry;
import cherry.sidedoor.value.ValueSnapshot.Fields;
import cherry.sidedoor.value.ValueSnapshot.Items;
import cherry.sidedoor.value.ValueSnapshot.Omitted;
import cherry.sidedoor.value.ValueSnapshot.OptionalValue;
import cherry.sidedoor.value.ValueSnapshot.Scalar;

/** 記録した値と、スクリプトから作った値の違い。値そのものは示さず、場所と種類だけを示す。 */
final class SnapshotDifferences {

    private final ScriptWriter writer;

    /** 並びの何番目かは区別しない。同じ違いは1つにまとめる。 */
    private final Set<String> notes = new LinkedHashSet<>();

    private SnapshotDifferences(ScriptWriter writer) {
        this.writer = writer;
    }

    /** @param writer スクリプトを書いたもの。どの項目を書かなかったかを知るために使う */
    static List<String> of(ValueSnapshot recorded, ValueSnapshot made, ScriptWriter writer) {
        SnapshotDifferences differences = new SnapshotDifferences(writer);
        differences.compare("", recorded, made);
        return List.copyOf(differences.notes);
    }

    /** 値を作れなかったときに、原因になりうる、写せなかった部分。 */
    static List<String> omissions(ValueSnapshot recorded) {
        SnapshotDifferences differences = new SnapshotDifferences(new ScriptWriter(false, Set.of(), Set.of()));
        differences.noteOmissions("", recorded);
        return List.copyOf(differences.notes);
    }

    /**
     * 写せなかった部分を、どの形でも同じように数える。型の違う形を、写せない項目がそこにないというだけで、良い形とみなさないように
     * する。
     */
    private void noteOmissions(String path, ValueSnapshot value) {
        switch (value) {
            case Omitted omitted when !omitted.isCircular() -> note(path, omission(omitted));
            case OptionalValue(var _, var content) when content != null -> noteOmissions(path, content);
            case Items(var _, var items) -> items.forEach(item -> noteOmissions(path + "[]", item));
            case Entries entries -> entries.entries().forEach(entry -> noteOmissions(path + "[]", entry.value()));
            case Fields(var _, var values) -> values.forEach(
                    (name, item) -> noteOmissions(path.isEmpty() ? name : path + "." + name, item));
            default -> {
            }
        }
    }

    private static String omission(Omitted omitted) {
        return "は含めていません(" + omitted.reason() + ")";
    }

    /** 同じとみなせるか。写せない部分どうしは、中身が同じとは限らないので、同じとはみなさない。 */
    private static boolean isSame(ValueSnapshot recorded, ValueSnapshot made) {
        return recorded.equals(made) && !hasUnknown(recorded);
    }

    private static boolean hasUnknown(ValueSnapshot value) {
        return switch (value) {
            case Omitted omitted -> !omitted.isCircular();
            case OptionalValue(var _, var content) -> content != null && hasUnknown(content);
            case Items(var _, var items) -> items.stream().anyMatch(SnapshotDifferences::hasUnknown);
            case Entries entries -> entries.entries().stream().anyMatch(entry -> hasUnknown(entry.value()));
            case Fields(var _, var values) -> values.values().stream().anyMatch(SnapshotDifferences::hasUnknown);
            default -> false;
        };
    }

    private void compare(String path, ValueSnapshot recorded, ValueSnapshot made) {
        if (isSame(recorded, made)) {
            return;
        }
        switch (recorded) {
            case Omitted omitted -> note(path, omission(omitted));
            case Scalar(var type, var _) when made instanceof Scalar other && other.type() == type ->
                note(path, "の値が違います");
            case OptionalValue(var type, var content) when made instanceof OptionalValue other
                    && other.type() == type && content != null && other.content() != null ->
                compare(path, content, other.content());
            case Items set when set.isSet() && made instanceof Items other && other.isSet() ->
                compareSets(path, set.items(), other.items(), set.kind().equals("SequencedSet"));
            case Items(var kind, var items) when made instanceof Items other && other.kind().equals(kind) ->
                compareItems(path, items, other.items());
            // どちらでもないコレクションを返せるのは、宣言の型が Collection などのときなので、List でもよい。
            case Items(var kind, var items) when made instanceof Items other && kind.equals("Collection")
                    && other.kind().equals("List") ->
                compareItems(path, items, other.items());
            case Entries entries when made instanceof Entries other -> {
                if (entries.caseInsensitive() && !other.caseInsensitive()) {
                    note(path, "は、キーの大文字と小文字を区別する Map になります(記録では区別しません)");
                }
                compareEntries(path, entries.entries(), other.entries());
            }
            case Fields fields when made instanceof Fields other -> compareFields(path, fields, other);
            default -> {
                note(path, "の型が違います(%s → %s)".formatted(recorded.kind(), made.kind()));
                noteOmissions(path, recorded);
            }
        }
    }

    private void compareItems(String path, List<ValueSnapshot> recorded, List<ValueSnapshot> made) {
        if (recorded.size() != made.size()) {
            note(path, "の件数が違います(%d → %d)".formatted(recorded.size(), made.size()));
            return;
        }
        for (int i = 0; i < recorded.size(); i++) {
            compare(path + "[]", recorded.get(i), made.get(i));
        }
    }

    private void compareSets(String path, List<ValueSnapshot> recorded, List<ValueSnapshot> made, boolean ordered) {
        compareItems(path, without(recorded, made), without(made, recorded));
        if (ordered && !recorded.equals(made) && Set.copyOf(recorded).equals(Set.copyOf(made))) {
            note(path, "の順が違います");
        }
    }

    /** ほかの側に、同じとみなせるものがない要素。 */
    private static List<ValueSnapshot> without(List<ValueSnapshot> items, List<ValueSnapshot> others) {
        Set<ValueSnapshot> set = Set.copyOf(others);
        return items.stream().filter(item -> hasUnknown(item) || !set.contains(item)).toList();
    }

    private void compareEntries(String path, List<Entry> recorded, List<Entry> made) {
        List<Entry> rest = new ArrayList<>(made);
        for (Entry entry : recorded) {
            Entry same = rest.stream().filter(other -> other.key().equals(entry.key())).findFirst().orElse(null);
            if (same == null) {
                note(path, "のキーが違います");
                return;
            }
            rest.remove(same);
            compare(path + "[]", entry.value(), same.value());
        }
        if (!rest.isEmpty()) {
            note(path, "のキーが違います");
        }
    }

    private void compareFields(String path, Fields recorded, Fields made) {
        if (recorded.type() != made.type()) {
            note(path, "の型が違います(%s → %s)".formatted(recorded.kind(), made.kind()));
        }
        for (Map.Entry<String, ValueSnapshot> field : recorded.values().entrySet()) {
            String name = path.isEmpty() ? field.getKey() : path + "." + field.getKey();
            ValueSnapshot other = made.values().get(field.getKey());
            if (other == null) {
                noteOmissions(name, field.getValue());
                continue;
            }
            if (isSame(field.getValue(), other)) {
                continue;
            }
            if (writer.excludes(recorded.type(), field.getKey())) {
                note(name, "は除きました(設定できない項目です)");
            } else {
                compare(name, field.getValue(), other);
            }
        }
    }

    private void note(String path, String message) {
        notes.add((path.isEmpty() ? "戻り値" : path) + " " + message);
    }
}
