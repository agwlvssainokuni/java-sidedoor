package cherry.sidedoor.web;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import cherry.sidedoor.AuditLog;
import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;
import cherry.sidedoor.invoke.MethodInvoker;
import cherry.sidedoor.resolve.BeanCandidate;
import cherry.sidedoor.resolve.BeanResolver;
import cherry.sidedoor.resolve.ClassResolver;
import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;
import cherry.sidedoor.stub.Stub;
import cherry.sidedoor.stub.StubRegistry;
import tools.jackson.databind.JsonNode;

/**
 * HTTP API。
 *
 * <p>対象アプリの型変換・JSON・例外処理の設定に左右されないよう、要求と応答を直接読み書きし、例外もここで応答にする。
 */
@Controller
@RequestMapping("/sidedoor/v1")
public class SidedoorController {

    private static final Logger LOG = LoggerFactory.getLogger(SidedoorController.class);

    private final ClassResolver classResolver;

    private final BeanResolver beanResolver;

    private final MethodInvoker methodInvoker;

    private final StubRegistry stubRegistry;

    private final ApiKey apiKey;

    private final ApiJson json;

    record StubView(String className, String method, String script) {

        static StubView of(Stub stub) {
            return new StubView(stub.className(), stub.notation(), stub.script());
        }
    }

    record StubsView(List<StubView> stubs) {
    }

    record RemovedView(int removed) {
    }

    record BeansView(List<BeanCandidate> beans) {
    }

    record MethodView(String method, String shortMethod, String returnType, String declaringClass) {
    }

    record MethodsView(List<MethodView> methods) {
    }

    public SidedoorController(ClassResolver classResolver, BeanResolver beanResolver, MethodInvoker methodInvoker,
            StubRegistry stubRegistry, ApiKey apiKey, ApiJson json) {
        this.classResolver = classResolver;
        this.beanResolver = beanResolver;
        this.methodInvoker = methodInvoker;
        this.stubRegistry = stubRegistry;
        this.apiKey = apiKey;
        this.json = json;
    }

    @PostMapping("/invocations")
    public void invoke(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> {
            JsonNode body = json.read(request);
            String className = required("className", text(body, "className"));
            String method = required("method", text(body, "method"));
            String script = text(body, "script");
            String beanName = text(body, "beanName");
            return audited(request, "INVOKE", className, method, script,
                    () -> InvocationView.of(methodInvoker.invoke(className, method, beanName, script), json),
                    view -> view.outcome().name());
        });
    }

    @GetMapping("/stubs")
    public void listStubs(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> new StubsView(
                stubRegistry.list(request.getParameter("className")).stream().map(StubView::of).toList()));
    }

    @DeleteMapping("/stubs")
    public void clearStubs(HttpServletRequest request, HttpServletResponse response) {
        String className = request.getParameter("className");
        respond(request, response, () -> audited(request, "STUB_CLEAR", className, null, null,
                () -> new RemovedView(stubRegistry.clear(className)), view -> "removed:" + view.removed()));
    }

    @GetMapping("/stub")
    public void getStub(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> StubView.of(
                stubRegistry.get(requiredParameter(request, "className"), requiredParameter(request, "method"))));
    }

    @PutMapping("/stub")
    public void putStub(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> {
            JsonNode body = json.read(request);
            String className = requiredParameter(request, "className");
            String method = requiredParameter(request, "method");
            String script = required("script", text(body, "script"));
            return audited(request, "STUB_PUT", className, method, script,
                    () -> StubView.of(stubRegistry.register(className, method, script)), view -> "OK");
        });
    }

    @DeleteMapping("/stub")
    public void removeStub(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> {
            String className = requiredParameter(request, "className");
            String method = requiredParameter(request, "method");
            return audited(request, "STUB_REMOVE", className, method, null,
                    () -> new RemovedView(stubRegistry.remove(className, method) ? 1 : 0),
                    view -> "removed:" + view.removed());
        });
    }

    @GetMapping("/beans")
    public void listBeans(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> {
            String className = request.getParameter("className");
            return new BeansView(beanResolver.candidates(
                    className == null || className.isBlank() ? null : classResolver.resolve(className)));
        });
    }

    @GetMapping("/methods")
    public void listMethods(HttpServletRequest request, HttpServletResponse response) {
        respond(request, response, () -> {
            String methodName = request.getParameter("methodName");
            List<Method> candidates = MethodResolver
                    .candidates(classResolver.resolve(requiredParameter(request, "className")));
            Map<String, Long> counts = candidates.stream()
                    .collect(Collectors.groupingBy(MethodNotation::shortened, Collectors.counting()));
            return new MethodsView(candidates.stream()
                    .filter(method -> methodName == null || methodName.isBlank()
                            || method.getName().equals(methodName.strip()))
                    .map(method -> new MethodView(MethodNotation.canonical(method),
                            counts.get(MethodNotation.shortened(method)) == 1 ? MethodNotation.shortened(method)
                                    : MethodNotation.canonical(method),
                            method.getReturnType().getTypeName(), method.getDeclaringClass().getName()))
                    .toList());
        });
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

    private void respond(HttpServletRequest request, HttpServletResponse response, Callable<?> action) {
        int status;
        String body;
        try {
            // フィルタでも検証しているが、対象アプリの設定(パスの接頭辞の追加など)によって、フィルタの範囲の外の
            // パスで公開されることがあるため、ここでも確かめる。
            apiKey.verify(request);
            body = json.format(action.call());
            status = HttpServletResponse.SC_OK;
        } catch (SidedoorException e) {
            body = json.format(ErrorView.of(e));
            status = e.code().status();
        } catch (Throwable e) {
            LOG.warn("想定外の例外が発生しました", e);
            body = json.format(ErrorView.ofUnexpected(e));
            status = ErrorCode.INTERNAL_ERROR.status();
        }
        try {
            json.write(response, status, body);
        } catch (IOException e) {
            LOG.debug("応答を書き込めません", e);
        }
    }
}
