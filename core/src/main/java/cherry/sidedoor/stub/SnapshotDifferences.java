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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cherry.sidedoor.record.ValueSnapshot;
import cherry.sidedoor.record.ValueSnapshot.Entries;
import cherry.sidedoor.record.ValueSnapshot.Entry;
import cherry.sidedoor.record.ValueSnapshot.Fields;
import cherry.sidedoor.record.ValueSnapshot.Items;
import cherry.sidedoor.record.ValueSnapshot.Omitted;
import cherry.sidedoor.record.ValueSnapshot.OptionalValue;
import cherry.sidedoor.record.ValueSnapshot.Scalar;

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

    private void compare(String path, ValueSnapshot recorded, ValueSnapshot made) {
        if (recorded.equals(made)) {
            return;
        }
        switch (recorded) {
            case Omitted(var reason) -> note(path, "は含めていません(" + reason + ")");
            case Scalar(var type, var _) when made instanceof Scalar other && other.type() == type ->
                note(path, "の値が違います");
            case OptionalValue(var type, var content) when made instanceof OptionalValue other
                    && other.type() == type && content != null && other.content() != null ->
                compare(path, content, other.content());
            case Items(var kind, var items) when made instanceof Items other && other.kind().equals(kind) ->
                compareItems(path, items, other.items(), kind.equals("Set"));
            case Entries(var entries) when made instanceof Entries other ->
                compareEntries(path, entries, other.entries());
            case Fields fields when made instanceof Fields other -> compareFields(path, fields, other);
            default -> note(path, "の型が違います(%s → %s)".formatted(recorded.kind(), made.kind()));
        }
    }

    private void compareItems(String path, List<ValueSnapshot> recorded, List<ValueSnapshot> made,
            boolean unordered) {
        if (recorded.size() != made.size()) {
            note(path, "の件数が違います(%d → %d)".formatted(recorded.size(), made.size()));
            return;
        }
        List<ValueSnapshot> left = recorded;
        List<ValueSnapshot> right = made;
        if (unordered) {
            left = without(recorded, made);
            right = without(made, recorded);
        }
        for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
            compare(path + "[]", left.get(i), right.get(i));
        }
    }

    private static List<ValueSnapshot> without(List<ValueSnapshot> items, List<ValueSnapshot> others) {
        Set<ValueSnapshot> set = Set.copyOf(others);
        return items.stream().filter(item -> !set.contains(item)).toList();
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
            if (other == null || field.getValue().equals(other)) {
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
