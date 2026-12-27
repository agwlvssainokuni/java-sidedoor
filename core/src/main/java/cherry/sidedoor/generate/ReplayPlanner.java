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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.generate.StubScriptGenerator.Counterpart;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.ReplayCall;
import cherry.sidedoor.record.RequestRecord;

/**
 * 成功した記録から、そのリクエストを何度でも成功させるスタブの組を作る。
 *
 * <p>失敗の原因を1つずつ直すと、原因の数だけ送り直すことになる。失敗した所より先で何が起きるかは、成功した記録に残っている。
 */
public class ReplayPlanner {

    private final StubScriptGenerator generator;

    public ReplayPlanner(StubScriptGenerator generator) {
        this.generator = generator;
    }

    /** 登録済みのスタブを調べる。 */
    @FunctionalInterface
    public interface Registered {

        /**
         * スクリプトを得る。登録していなければ null。
         *
         * @param name 名前のないものなら空文字
         */
        @Nullable String script(CallTarget target, String name);
    }

    /**
     * スタブの組を作る。登録はしない。
     *
     * @param target 比べる、失敗した記録。なければ null
     */
    public ReplayPlan plan(RequestRecord base, @Nullable RequestRecord target, Registered registered) {
        // 1つのスクリプトは、そのリクエストの中の、同じメソッドの呼出しをすべてまとめたものになる。
        Map<CallTarget, List<ReplayCall>> calls = new LinkedHashMap<>();
        ReplayCall.of(base, target)
                .forEach(call -> calls.computeIfAbsent(call.base().target(), key -> new ArrayList<>()).add(call));
        List<ReplayPlan.Stub> stubs = new ArrayList<>();
        List<ReplayPlan.Unavailable> unavailable = new ArrayList<>();
        calls.forEach((callTarget, each) -> {
            ReplayCall call = each.stream().min(Comparator.comparing(one -> !one.needed())).orElseThrow();
            CallRecord counterpart = call.target();
            try {
                ProposedStub proposed = generator.propose(base, call.base(),
                        target == null || counterpart == null ? null : new Counterpart(target, counterpart),
                        name -> registered.script(callTarget, name));
                stubs.add(stub(call, proposed));
            } catch (SidedoorException e) {
                if (e.code() != ErrorCode.SCRIPT_UNAVAILABLE) {
                    throw e;
                }
                // 結果の同じ呼出しは、失敗の原因にならないので、作れなくても困らない。
                if (target == null || call.difference() != null) {
                    unavailable.add(new ReplayPlan.Unavailable(call.base().index(), callTarget.className(),
                            callTarget.method(), String.valueOf(e.getMessage())));
                }
            }
        });
        return new ReplayPlan(stubs, unavailable);
    }

    private static ReplayPlan.Stub stub(ReplayCall call, ProposedStub proposed) {
        ProposedStub.Form form = proposed.forms().getFirst();
        // 引数で見分けられないものは、ほかのリクエストにも同じ結果を返す。採番なら、同じ番号になる。原因とみてよいときだけ勧める。
        boolean recommended = call.needed()
                && (form.form() == ProposedStub.Kind.CONDITIONAL || ReplayCall.isCause(call.difference()));
        return new ReplayPlan.Stub(call.base().index(), proposed.className(), proposed.method(), call.difference(),
                recommended, form.name(), form.form(), form.script(), form.notes(), form.warnings());
    }
}
