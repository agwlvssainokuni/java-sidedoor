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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.CallTarget;
import cherry.sidedoor.record.RequestRecord;

/** 記録の処理が失敗しても、リクエストの処理は変わらない。コンテナで動かす場合は {@link RecordingApiTest} で確かめる。 */
class RecordingFilterTest {

    static class BrokenException extends ServletException {

        private static final long serialVersionUID = 1L;

        @Override
        public Throwable getRootCause() {
            throw new IllegalStateException("getRootCause");
        }
    }

    private final CallRecorder recorder = new CallRecorder();

    private final RecordingFilter filter = new RecordingFilter(recorder, "/sidedoor");

    private void doFilter(HttpServletRequest request, Exception thrown) throws ServletException, IOException {
        recorder.setEnabled(true);
        FilterChain chain = (_, _) -> {
            recorder.current().start(new CallTarget("a.Service", "call()"), "", false, false, null, new Object[0])
                    .returned(1);
            switch (thrown) {
                case ServletException e -> throw e;
                case IOException e -> throw e;
                case RuntimeException e -> throw e;
                default -> throw new IllegalArgumentException(thrown);
            }
        };
        filter.doFilter(request, new MockHttpServletResponse(), chain);
    }

    @Test
    void 投げられた例外をそのまま投げ包まれた中の例外を残す() {
        IllegalStateException cause = new IllegalStateException("cause");
        for (Exception thrown : new Exception[] { new ServletException("wrapper", cause), cause }) {
            assertThatThrownBy(() -> doFilter(new MockHttpServletRequest(), thrown)).isSameAs(thrown);
        }
        assertThatThrownBy(() -> doFilter(new MockHttpServletRequest(), new ServletException("alone")))
                .isInstanceOf(ServletException.class);
        assertThat(recorder.records()).extracting(RequestRecord::status).containsOnly(500);
        assertThat(recorder.records()).extracting(record -> record.exception().message())
                .containsExactly("alone", "cause", "cause");
        assertThat(recorder.current()).isNull();
    }

    @Test
    void 例外を調べられなくても元の例外を投げる() {
        BrokenException thrown = new BrokenException();
        assertThatThrownBy(() -> doFilter(new MockHttpServletRequest(), thrown)).isSameAs(thrown);
        assertThat(recorder.records().getFirst().exception().type()).isEqualTo(BrokenException.class.getName());
    }

    @Test
    void リクエストを調べられなくても処理を続ける() {
        IOException thrown = new IOException("届いた");
        FilterChain chain = (_, _) -> {
            throw thrown;
        };
        recorder.setEnabled(true);
        MockHttpServletRequest broken = new MockHttpServletRequest() {
            @Override
            public String getQueryString() {
                throw new IllegalStateException("getQueryString");
            }
        };
        assertThatThrownBy(() -> filter.doFilter(broken, new MockHttpServletResponse(), chain)).isSameAs(thrown);
        assertThat(recorder.records()).isEmpty();
    }
}
