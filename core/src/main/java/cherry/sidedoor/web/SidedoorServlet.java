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

package cherry.sidedoor.web;

import java.io.IOException;
import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonInclude;

import cherry.sidedoor.AuditLog;
import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.generate.ReplayPlan;
import cherry.sidedoor.generate.ReplayPlanner;
import cherry.sidedoor.generate.StubScriptGenerator;
import cherry.sidedoor.generate.StubScriptGenerator.Counterpart;
import cherry.sidedoor.invoke.MethodInvoker;
import cherry.sidedoor.record.CallRecord;
import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.RecordPairs;
import cherry.sidedoor.record.RequestRecord;
import cherry.sidedoor.resolve.BeanCandidate;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.stub.Stub;
import cherry.sidedoor.stub.StubArchive;
import cherry.sidedoor.stub.StubRegistry;
import cherry.sidedoor.web.RecordViews.ComparisonView;
import cherry.sidedoor.web.RecordViews.RecordView;
import cherry.sidedoor.web.RecordViews.RecordingView;
import cherry.sidedoor.web.RecordViews.RecordsView;
import tools.jackson.databind.JsonNode;

/**
 * HTTP API。{@code /sidedoor/*} に登録する。
 *
 * <p>対象アプリの Spring MVC の設定(型変換、例外処理、CORS、API バージョニング、インタセプタなど)に左右されないよう、
 * {@code DispatcherServlet} を通さない独立したサーブレットとする。
 */
public class SidedoorServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private static final Logger LOG = LoggerFactory.getLogger(SidedoorServlet.class);

    /** JSON ではなく、そのまま書く応答の本文。{@link Operation} が返すと、JSON にせずに書く。 */
    private static final class Attachment {

        private final String contentType;

        private final String fileName;

        private final byte[] content;

        Attachment(String contentType, String fileName, byte[] content) {
            this.contentType = contentType;
            this.fileName = fileName;
            this.content = content;
        }

        void write(HttpServletResponse response) throws IOException {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setContentType(contentType);
            response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
            response.setContentLength(content.length);
            response.getOutputStream().write(content);
            response.getOutputStream().flush();
        }
    }

    /** 応答の本文にする値を返す。 */
    private interface Operation {

        Object execute(HttpServletRequest request) throws Exception;
    }

    private final transient ClassResolver classResolver;

    private final transient BeanResolver beanResolver;

    private final transient MethodInvoker methodInvoker;

    private final transient StubRegistry stubRegistry;

    private final transient CallRecorder recorder;

    private final transient StubScriptGenerator scriptGenerator;

    private final transient ReplayPlanner replayPlanner;

    private final transient RequestGuard guard;

    private final String startedAt = OffsetDateTime.now(ZoneId.systemDefault()).toString();

    private final @Nullable String version = version(SidedoorServlet.class.getPackage());

    private final transient ApiJson json;

    /** パス、HTTP メソッドごとの処理。 */
    private final transient Map<String, Map<String, Operation>> operations = Map.ofEntries(
            Map.entry("/v1/invocations", Map.of("POST", this::invoke)),
            Map.entry("/v1/stubs", Map.of("GET", this::listStubs, "DELETE", this::clearStubs)),
            Map.entry("/v1/stub-archive", Map.of("GET", this::archiveStubs)),
            Map.entry("/v1/stub", Map.of("GET", this::getStub, "PUT", this::putStub, "DELETE", this::removeStub)),
            Map.entry("/v1/beans", Map.of("GET", this::listBeans)),
            Map.entry("/v1/methods", Map.of("GET", this::listMethods)),
            Map.entry("/v1/recording", Map.of("GET", this::getRecording, "PUT", this::putRecording)),
            Map.entry("/v1/records", Map.of("GET", this::listRecords, "DELETE", this::clearRecords)),
            Map.entry("/v1/record", Map.of("GET", this::getRecord)),
            Map.entry("/v1/record-script", Map.of("GET", this::writeScript)),
            Map.entry("/v1/comparison", Map.of("GET", this::compareRecords)),
            Map.entry("/v1/replay", Map.of("GET", this::planReplay)));

    /**
     * @param name なければ null
     * @param failure 最後に失敗した理由。失敗していなければ null
     * @param ineffective 効かない見込みの理由。なければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StubView(String className, String method, @Nullable String name, String script, long runs, long replaced,
            long failed, @Nullable String failure, long skipped, @Nullable String ineffective) {

        static StubView of(Stub stub) {
            return new StubView(stub.className(), stub.notation(), stub.name().isEmpty() ? null : stub.name(),
                    stub.script(), stub.runs(), stub.replaced(), stub.failed(), stub.failure(), stub.skipped(),
                    stub.ineffective());
        }
    }

    /**
     * @param startedAt 対象アプリが起動した時刻。違っていれば、前に登録したスタブは失われている
     * @param version 組み込んだ core の版。分からなければ null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StubsView(String startedAt, @Nullable String version, List<StubView> stubs) {
    }

    record RemovedView(int removed) {
    }

    record BeansView(List<BeanCandidate> beans) {
    }

    /** {@code actualMethod} と {@code actualReturnType} は、型変数を解決した型が消去した型と違うときだけ出力する。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MethodView(String method, String shortMethod, String returnType, String declaringClass,
            @Nullable String actualMethod, @Nullable String actualReturnType) {
    }

    record MethodsView(List<MethodView> methods) {
    }

    public SidedoorServlet(ClassResolver classResolver, BeanResolver beanResolver, MethodInvoker methodInvoker,
            StubRegistry stubRegistry, CallRecorder recorder, StubScriptGenerator scriptGenerator,
            RequestGuard guard, ApiJson json) {
        this.classResolver = classResolver;
        this.beanResolver = beanResolver;
        this.methodInvoker = methodInvoker;
        this.stubRegistry = stubRegistry;
        this.recorder = recorder;
        this.scriptGenerator = scriptGenerator;
        this.replayPlanner = new ReplayPlanner(scriptGenerator);
        this.guard = guard;
        this.json = json;
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        int status;
        String body;
        Attachment attachment = null;
        try {
            // フィルタは、対象アプリの中で転送(forward)された要求には動かないため、ここでも確かめる。
            guard.verify(request);
            Object result = find(request, response).execute(request);
            if (result instanceof Attachment made) {
                attachment = made;
            }
            body = attachment == null ? json.format(result) : "";
            status = HttpServletResponse.SC_OK;
        } catch (SidedoorException e) {
            body = json.format(ErrorView.of(e));
            status = e.code().status();
        } catch (Throwable e) {
            LOG.warn("想定外の例外が発生しました", e);
            body = json.format(ErrorView.ofUnexpected(e));
            status = ErrorCode.INTERNAL_ERROR.status();
        }
        // 書き始めてからの失敗(相手が切断したときなど)に、エラーの JSON を重ねない。
        if (attachment == null) {
            json.write(response, status, body);
        } else {
            attachment.write(response);
        }
    }

    /** パスと HTTP メソッドに対応する処理を探す。パスだけが合うときは、{@code Allow} ヘッダも付ける。 */
    private Operation find(HttpServletRequest request, HttpServletResponse response) {
        Map<String, Operation> resource = operations.get(String.valueOf(request.getPathInfo()));
        if (resource == null) {
            throw new SidedoorException(ErrorCode.PATH_NOT_FOUND, "パスが定義されていません: "
                    + request.getServletPath() + Objects.requireNonNullElse(request.getPathInfo(), ""));
        }
        Operation operation = resource.get(request.getMethod());
        if (operation == null) {
            String allow = String.join(", ", resource.keySet().stream().sorted().toList());
            response.setHeader("Allow", allow);
            throw new SidedoorException(ErrorCode.HTTP_METHOD_NOT_ALLOWED,
                    "HTTP メソッド %s は許可されていません。許可するのは %s です".formatted(request.getMethod(), allow));
        }
        return operation;
    }

    private Object invoke(HttpServletRequest request) throws Exception {
        JsonNode body = json.read(request);
        String className = required("className", text(body, "className"));
        String method = required("method", text(body, "method"));
        String script = text(body, "script");
        String beanName = text(body, "beanName");
        return audited(request, "INVOKE", className, method, script,
                () -> InvocationView.of(methodInvoker.invoke(className, method, beanName, script), json),
                view -> view.outcome().name());
    }

    private Object listStubs(HttpServletRequest request) {
        return new StubsView(startedAt, version, stubRegistry.list(request.getParameter("className")).stream().map(StubView::of).toList());
    }

    /** jar のマニフェストにある版。アプリの jar にまとめ直されていると、アプリの版が書いてあるので使わない。 */
    static @Nullable String version(Package origin) {
        return "java-sidedoor-core".equals(origin.getImplementationTitle()) ? origin.getImplementationVersion() : null;
    }

    private Object archiveStubs(HttpServletRequest request) throws IOException {
        return new Attachment("application/zip", "sidedoor-stubs.zip",
                StubArchive.create(stubRegistry.list(request.getParameter("className"))));
    }

    private Object clearStubs(HttpServletRequest request) throws Exception {
        String className = request.getParameter("className");
        return audited(request, "STUB_CLEAR", className, null, null,
                () -> new RemovedView(stubRegistry.clear(className)), view -> "removed:" + view.removed());
    }

    private Object getStub(HttpServletRequest request) {
        return StubView.of(stubRegistry.get(requiredParameter(request, "className"),
                requiredParameter(request, "method"), request.getParameter("name")));
    }

    private Object putStub(HttpServletRequest request) throws Exception {
        JsonNode body = json.read(request);
        String className = requiredParameter(request, "className");
        String method = requiredParameter(request, "method");
        String name = request.getParameter("name");
        String script = required("script", text(body, "script"));
        return audited(request, "STUB_PUT", className, named(method, name), script,
                () -> StubView.of(stubRegistry.register(className, method, name, script)), view -> "OK");
    }

    private Object removeStub(HttpServletRequest request) throws Exception {
        String className = requiredParameter(request, "className");
        String method = requiredParameter(request, "method");
        String name = request.getParameter("name");
        return audited(request, "STUB_REMOVE", className, named(method, name), null,
                () -> new RemovedView(stubRegistry.remove(className, method, name) ? 1 : 0),
                view -> "removed:" + view.removed());
    }

    /** 監査ログに残す、スタブの対象。ファイル名と同じ形にする。 */
    private static String named(String method, @Nullable String name) {
        return name == null || name.isEmpty() ? method : method + "@" + name;
    }

    private Object listBeans(HttpServletRequest request) {
        String className = request.getParameter("className");
        return new BeansView(beanResolver.candidates(
                className == null || className.isBlank() ? null : classResolver.resolve(className)));
    }

    private Object listMethods(HttpServletRequest request) {
        String methodName = request.getParameter("methodName");
        Class<?> type = classResolver.resolve(requiredParameter(request, "className"));
        List<Method> candidates = MethodResolver.candidates(type);
        Function<Method, String> display = MethodNotation.display(candidates);
        return new MethodsView(candidates.stream()
                .filter(method -> methodName == null || methodName.isBlank()
                        || method.getName().equals(methodName.strip()))
                .map(method -> new MethodView(MethodNotation.canonical(method),
                        display.apply(method),
                        method.getReturnType().getTypeName(), method.getDeclaringClass().getName(),
                        MethodNotation.actual(method, type), MethodNotation.actualReturnType(method, type)))
                .toList());
    }

    private Object getRecording(HttpServletRequest request) {
        return new RecordingView(recorder.isEnabled(), recorder.maskedNames());
    }

    private Object putRecording(HttpServletRequest request) throws Exception {
        JsonNode enabled = json.read(request).get("enabled");
        if (enabled == null || !enabled.isBoolean()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, "enabled は必須です。真偽値としてください");
        }
        return audited(request, enabled.booleanValue() ? "RECORD_START" : "RECORD_STOP", null, null, null, () -> {
            recorder.setEnabled(enabled.booleanValue());
            return new RecordingView(enabled.booleanValue(), recorder.maskedNames());
        }, view -> "OK");
    }

    private Object listRecords(HttpServletRequest request) {
        return RecordsView.of(recorder.records());
    }

    private Object clearRecords(HttpServletRequest request) throws Exception {
        return audited(request, "RECORD_CLEAR", null, null, null, () -> new RemovedView(recorder.clear()),
                view -> "removed:" + view.removed());
    }

    private Object getRecord(HttpServletRequest request) {
        return RecordView.detail(record(requiredId(request, "id")));
    }

    private Object writeScript(HttpServletRequest request) {
        RequestRecord record = record(requiredId(request, "id"));
        CallRecord call = call(record, requiredId(request, "call"));
        Counterpart counterpart = counterpart(request, call);
        return scriptGenerator.propose(record, call, counterpart, name -> {
            Stub registered = stubRegistry.find(call.target().className(), call.target().method(), name);
            return registered == null ? null : registered.script();
        });
    }

    /** 比べた相手。指定がなければ null。 */
    private @Nullable Counterpart counterpart(HttpServletRequest request, CallRecord call) {
        if (request.getParameter("target") == null && request.getParameter("targetCall") == null) {
            return null;
        }
        RequestRecord target = record(requiredId(request, "target"));
        CallRecord counterpart = call(target, requiredId(request, "targetCall"));
        if (!counterpart.target().equals(call.target())) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST,
                    "target と targetCall には、同じメソッドの呼出しを指定してください");
        }
        return new Counterpart(target, counterpart);
    }

    private ReplayPlan planReplay(HttpServletRequest request) {
        RequestRecord base = record(requiredId(request, "base"));
        return replayPlanner.plan(base, optionalRecord(request, "target"), (target, name) -> {
            Stub registered = stubRegistry.find(target.className(), target.method(), name);
            return registered == null ? null : registered.script();
        });
    }

    private Object compareRecords(HttpServletRequest request) {
        RequestRecord base = optionalRecord(request, "base");
        RequestRecord target = optionalRecord(request, "target");
        if (base != null && target != null) {
            return ComparisonView.of(base, target);
        }
        RecordPairs pairs = new RecordPairs(recorder.records());
        if (base == null && target == null) {
            RecordPairs.Pair suggested = pairs.suggested();
            base = suggested == null ? null : suggested.base();
            target = suggested == null ? null : suggested.target();
        } else if (target != null) {
            base = pairs.baseFor(target);
        } else if (base != null) {
            target = pairs.targetFor(base);
        }
        if (base == null || target == null) {
            throw new SidedoorException(ErrorCode.RECORD_NOT_FOUND,
                    "比べる相手の記録がありません。同じリクエストの成功と、その後の失敗を記録するか、base と target を指定してください");
        }
        return ComparisonView.of(base, target);
    }

    private @Nullable RequestRecord optionalRecord(HttpServletRequest request, String name) {
        return request.getParameter(name) == null ? null : record(requiredId(request, name));
    }

    private RequestRecord record(long id) {
        RequestRecord record = recorder.find(id);
        if (record == null) {
            throw new SidedoorException(ErrorCode.RECORD_NOT_FOUND, recorder.isPushedOut(id)
                    // 2回目が失敗するリクエストは、同じ内容で送り直しても、成功の記録を取れない。
                    ? ("記録 %d は、新しい記録に押し出されて消えました(残るのは新しい%d件まで)。リクエストを送り直して、記録し直してください。"
                            + "同じ内容では成功しないときは、番号などの値を変えて送ってください。")
                            .formatted(RequestRecord.numberOf(id), CallRecorder.MAX_RECORDS)
                    : "記録 %d がありません。記録は、消したときと、対象アプリを起動し直したときになくなります"
                            .formatted(RequestRecord.numberOf(id)));
        }
        return record;
    }

    private static CallRecord call(RequestRecord record, long index) {
        return record.calls().stream().filter(call -> call.index() == index).findFirst()
                .orElseThrow(() -> new SidedoorException(ErrorCode.RECORD_NOT_FOUND,
                        "記録 %d に呼出しがありません: %d".formatted(record.number(), index)));
    }

    private static long requiredId(HttpServletRequest request, String name) {
        try {
            return Long.parseLong(requiredParameter(request, name).strip());
        } catch (NumberFormatException e) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, name + " は整数としてください");
        }
    }

    private static @Nullable String text(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, name + " は文字列としてください");
        }
        return node.stringValue();
    }

    private static String requiredParameter(HttpServletRequest request, String name) {
        return required(name, request.getParameter(name));
    }

    private static String required(String name, @Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new SidedoorException(ErrorCode.INVALID_REQUEST, name + " は必須です");
        }
        return value;
    }

    /** 操作を行い、成否によらず監査ログに記録する。 */
    private static <T> T audited(HttpServletRequest request, String operation, @Nullable String className,
            @Nullable String method, @Nullable String script, Callable<T> action, Function<T, String> describe)
            throws Exception {
        String result = ErrorCode.INTERNAL_ERROR.name();
        try {
            T value = action.call();
            result = describe.apply(value);
            return value;
        } catch (SidedoorException e) {
            result = e.code().name();
            throw e;
        } finally {
            AuditLog.record(operation, className, method, result, request.getRemoteAddr(), script);
        }
    }
}
