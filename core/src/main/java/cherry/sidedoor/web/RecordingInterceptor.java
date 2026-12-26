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

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.servlet.HandlerInterceptor;

import cherry.sidedoor.record.CallRecorder;
import cherry.sidedoor.record.RequestRecording;

/** 処理中の記録に、これからコントローラに入ることを残す。 */
public class RecordingInterceptor implements HandlerInterceptor {

    private final CallRecorder recorder;

    public RecordingInterceptor(CallRecorder recorder) {
        this.recorder = recorder;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        RequestRecording recording = recorder.current();
        // コントローラに届く前に断られたリクエストの、エラー画面は除く。
        if (recording != null && request.getDispatcherType() != DispatcherType.ERROR) {
            recording.enterHandler();
        }
        return true;
    }
}
