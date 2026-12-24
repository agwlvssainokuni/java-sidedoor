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

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallRecorder.Binding;
import cherry.sidedoor.record.RequestRecording;

/**
 * 対象アプリへのリクエストごとに、処理の中の呼出しを記録する。
 *
 * <p>1つのリクエストで、最初の処理のほかに、非同期の処理の再開やエラー画面への転送でも動く。どれも同じ記録に加え、終わるたびに
 * 記録を置き換える。この後に処理が続くかどうかは、分からないためである。
 */
public class RecordingFilter implements Filter {

    private static final Logger LOG = LoggerFactory.getLogger(RecordingFilter.class);

    /** 処理中の記録を持たせる、リクエストの属性。 */
    private static final String ATTRIBUTE = RecordingFilter.class.getName() + ".recording";

    private final CallRecorder recorder;

    /** API の要求を見分ける、サーブレットのパス。 */
    private final String apiPath;

    public RecordingFilter(CallRecorder recorder, String apiPath) {
        this.recorder = recorder;
        this.apiPath = apiPath;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        RequestRecording recording = recordingOf((HttpServletRequest) request);
        if (recording == null) {
            chain.doFilter(request, response);
            return;
        }
        boolean failed = true;
        try (Binding _ = recorder.bind(recording)) {
            chain.doFilter(request, response);
            failed = false;
        } catch (Throwable e) {
            recording.fail(unwrap(e));
            throw e;
        } finally {
            finish(recording, request, (HttpServletResponse) response, failed);
        }
    }

    /** 記録しないときは null。 */
    private @Nullable RequestRecording recordingOf(HttpServletRequest request) {
        try {
            if (request.getDispatcherType() != DispatcherType.REQUEST) {
                return request.getAttribute(ATTRIBUTE) instanceof RequestRecording recording ? recording : null;
            }
            if (!recorder.isEnabled() || apiPath.equals(request.getServletPath())) {
                return null;
            }
            String query = request.getQueryString();
            RequestRecording recording = recorder.start(
                    request.getMethod() + " " + request.getRequestURI() + (query == null ? "" : "?" + query));
            request.setAttribute(ATTRIBUTE, recording);
            return recording;
        } catch (Throwable e) {
            LOG.warn("呼出しの記録を始められません", e);
            return null;
        }
    }

    /** Spring MVC などが包んだ、元の例外。包まれていないか、取り出せなければ、そのままとする。 */
    private static Throwable unwrap(Throwable e) {
        try {
            return e instanceof ServletException wrapper && wrapper.getRootCause() != null ? wrapper.getRootCause()
                    : e;
        } catch (Throwable failure) {
            return e;
        }
    }

    /** 記録を残す。何が起きても、元の処理の結果を変えない。 */
    private void finish(RequestRecording recording, ServletRequest request, HttpServletResponse response,
            boolean failed) {
        try {
            if (!failed && request.isAsyncStarted()) {
                // 別のスレッドが処理を続けている。コンテナのスレッドへ戻らずに、応答を終えることもある。
                request.getAsyncContext().addListener(new AsyncCompletion(recording, response));
            } else {
                recorder.finish(recording, response.getStatus());
            }
        } catch (Throwable e) {
            LOG.warn("呼出しの記録を残せません", e);
        }
    }

    private final class AsyncCompletion implements AsyncListener {

        private final RequestRecording recording;

        private final HttpServletResponse response;

        AsyncCompletion(RequestRecording recording, HttpServletResponse response) {
            this.recording = recording;
            this.response = response;
        }

        @Override
        public void onComplete(AsyncEvent event) {
            try {
                recorder.finish(recording, response.getStatus());
            } catch (Throwable e) {
                LOG.warn("呼出しの記録を残せません", e);
            }
        }

        @Override
        public void onTimeout(AsyncEvent event) {
        }

        @Override
        public void onError(AsyncEvent event) {
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
        }
    }
}
