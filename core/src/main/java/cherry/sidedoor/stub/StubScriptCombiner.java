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

import org.jspecify.annotations.Nullable;

import cherry.sidedoor.script.ScriptEvaluator;
import cherry.sidedoor.script.ScriptException;
import cherry.sidedoor.stub.StubScript.Form;

/**
 * 記録から作った条件を、登録済みのスクリプトに書き足す。
 *
 * <p>スタブはメソッドごとに1つしか登録できず、置き換えると、先に登録した引数の分が効かなくなるためである。
 */
public class StubScriptCombiner {

    private final ScriptEvaluator scriptEvaluator;

    public StubScriptCombiner(ScriptEvaluator scriptEvaluator) {
        this.scriptEvaluator = scriptEvaluator;
    }

    /**
     * 書き足した形を作る。登録はしない。
     *
     * @param made {@link StubScriptGenerator} が作ったもの
     * @param registered 登録済みのスクリプト
     * @return どちらかが、記録から作った条件付きの形でなければ null
     */
    public @Nullable Form combine(StubScript made, String registered) {
        ConditionalScript added = made.conditional() ? ConditionalScript.parse(made.script()) : null;
        ConditionalScript existing = ConditionalScript.parse(registered);
        if (added == null || existing == null) {
            return null;
        }
        String script = existing.with(added).text();
        try {
            scriptEvaluator.checkSyntax(script);
        } catch (ScriptException e) {
            return null;
        }
        return new Form(script, made.notes());
    }
}
