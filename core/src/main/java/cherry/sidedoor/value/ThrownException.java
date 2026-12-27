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

package cherry.sidedoor.value;

import org.jspecify.annotations.Nullable;

/** 投げられた例外の、型とメッセージ。 */
public record ThrownException(String type, @Nullable String message) {

    private static final int MAX_MESSAGE = 1000;

    /** メッセージが長すぎて、途中で切ってあるか。 */
    public boolean isMessageCut() {
        return message != null && message.length() >= MAX_MESSAGE && message.endsWith(SummaryWriter.ELLIPSIS);
    }

    public static ThrownException of(Throwable e) {
        return of(e, SecretMask.NONE);
    }

    static ThrownException of(Throwable e, SecretMask mask) {
        return new ThrownException(e.getClass().getName(), message(e, mask));
    }

    private static @Nullable String message(Throwable e, SecretMask mask) {
        String message = messageOf(e);
        return message == null ? null : SummaryWriter.limit(mask.maskText(message), MAX_MESSAGE);
    }

    /** 例外のメッセージ。アプリのクラスのメソッドを呼ぶので、得られないことがある。そのときは、その理由にする。 */
    public static @Nullable String messageOf(Throwable e) {
        try {
            return e.getMessage();
        } catch (Throwable failure) {
            return "(メッセージを取得できません: " + failure.getClass().getName() + ")";
        }
    }
}
