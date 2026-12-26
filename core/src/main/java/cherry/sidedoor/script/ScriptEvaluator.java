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

package cherry.sidedoor.script;

import java.util.stream.StreamSupport;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.PolyglotException.StackFrame;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.SourceSection;
import org.graalvm.polyglot.Value;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;

/**
 * JavaScript を評価する。複数のスレッドから同時に使える。
 *
 * <p>評価ごとに新しいコンテキストを使い、状態を持ち越さない。コンテキストは閉じない。{@code Java.extend} などで作った
 * オブジェクトが、評価の後で使われるためである。参照されなくなればガベージコレクションで回収される。
 */
public class ScriptEvaluator {

    private static final String LANGUAGE = "js";

    private static final String SOURCE_NAME = "script.js";

    private final ApplicationContext applicationContext;

    private final @Nullable ClassLoader classLoader;

    private final ObjectMaker objectMaker;

    private @Nullable Engine engine;

    public ScriptEvaluator(ApplicationContext applicationContext, @Nullable ClassLoader classLoader) {
        this(applicationContext, classLoader, new ValueConverter(classLoader));
    }

    /**
     * @param classLoader スクリプトから使うクラスを探すクラスローダー
     * @param valueConverter スクリプトの {@code make} と {@code copy} で、項目の値を変換するためのもの
     */
    public ScriptEvaluator(ApplicationContext applicationContext, @Nullable ClassLoader classLoader,
            ValueConverter valueConverter) {
        this.applicationContext = applicationContext;
        this.classLoader = classLoader;
        this.objectMaker = new ObjectMaker(classLoader, valueConverter);
    }

    /**
     * スクリプトを評価する。
     *
     * @param args スクリプトから {@code args} と、位置ごとの変数(<code>arg0</code> など)で参照できる値
     */
    public ScriptResult evaluate(String script, @Nullable Object... args) {
        try {
            Context context = newContext();
            ScriptValues values = new ScriptValues(context);
            Value value = evaluate(context, script, args);
            return new ScriptResult(values.toJava(value), ScriptValues.isUndefined(value));
        } catch (PolyglotException e) {
            throw translate(e);
        }
    }

    /**
     * スタブのスクリプトを評価する。
     *
     * @param original スクリプトから {@code proceed()} で呼べる元の処理。その戻り値がスクリプトの値なら、同じオブジェクトを返す
     * @param args {@link #evaluate(String, Object...)} と同じ
     */
    public ScriptResult evaluate(String script, OriginalCall original, @Nullable Object[] args) {
        try {
            Context context = newContext();
            ScriptValues values = new ScriptValues(context);
            ProceedFunction proceed = bindProceed(context, original);
            Value value = evaluate(context, script, args);
            for (Object result : proceed.results()) {
                if (values.isSame(value, context.asValue(result))) {
                    return new ScriptResult(result, false, true);
                }
            }
            return new ScriptResult(values.toJava(value), ScriptValues.isUndefined(value));
        } catch (PolyglotException e) {
            throw translate(e);
        }
    }

    /** スタブのスクリプトを評価し、値を捨てる。値が Java の値にできないものでもよい。 */
    public void execute(String script, OriginalCall original, @Nullable Object[] args) {
        try {
            Context context = newContext();
            bindProceed(context, original);
            evaluate(context, script, args);
        } catch (PolyglotException e) {
            throw translate(e);
        }
    }

    private static ProceedFunction bindProceed(Context context, OriginalCall original) {
        ProceedFunction proceed = new ProceedFunction(original);
        bind(context, proceed);
        return proceed;
    }

    private static void bind(Context context, ScriptFunction function) {
        context.getBindings(LANGUAGE).putMember(function.name(), function);
    }

    private Value evaluate(Context context, String script, @Nullable Object[] args) {
        bind(context, new MakeFunction(objectMaker));
        bind(context, new CopyFunction(objectMaker));
        Value bindings = context.getBindings(LANGUAGE);
        bindings.putMember("appctx", applicationContext);
        bindings.putMember("args", args);
        for (int i = 0; i < args.length; i++) {
            bindings.putMember("arg" + i, args[i]);
        }
        return context.eval(source(script));
    }

    /** 評価せずに、構文だけを検査する。 */
    public void checkSyntax(String script) {
        try {
            newContext().parse(source(script));
        } catch (PolyglotException e) {
            throw translate(e);
        }
    }

    private Context newContext() {
        Context.Builder builder = Context.newBuilder(LANGUAGE).engine(engine()).allowAllAccess(true);
        if (classLoader != null) {
            builder.hostClassLoader(classLoader);
        }
        return builder.build();
    }

    /** 対象アプリの起動を遅くしないよう、最初に使うときに作る。 */
    private synchronized Engine engine() {
        if (engine == null) {
            engine = Engine.newBuilder(LANGUAGE).option("engine.WarnInterpreterOnly", "false").build();
        }
        return engine;
    }

    private static Source source(String script) {
        return Source.newBuilder(LANGUAGE, script, SOURCE_NAME).buildLiteral();
    }

    private static ScriptException translate(PolyglotException e) {
        if (e.isHostException() && !(e.asHostException() instanceof MisuseException)) {
            Throwable hostException = e.asHostException();
            return ScriptException.ofHostException(hostException + location(e), hostException);
        }
        // 構文エラーのメッセージには、位置と該当行がすでに入っている。
        String message = String.valueOf(e.getMessage());
        return new ScriptException(e.isSyntaxError() ? message.strip() : message + location(e), e);
    }

    /** エラーの位置。{@code throw} 文などでは例外自身が位置を持たないので、スタックトレースから探す。 */
    private static String location(PolyglotException e) {
        SourceSection section = e.getSourceLocation();
        if (section == null) {
            section = StreamSupport.stream(e.getPolyglotStackTrace().spliterator(), false)
                    .filter(StackFrame::isGuestFrame)
                    .map(StackFrame::getSourceLocation)
                    .filter(s -> s != null && s.hasLines())
                    .findFirst().orElse(null);
        }
        return section == null || !section.hasLines() ? ""
                : " (%s:%d:%d)".formatted(SOURCE_NAME, section.getStartLine(), section.getStartColumn());
    }
}
