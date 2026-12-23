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

package cherry.sidedoor.demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** 呼出しとスタブの対象になる業務処理の例。 */
@Service
public class SampleService {

    public record Dto1(@Nullable Long val1, @Nullable Long val2) {
    }

    public record Dto2(@Nullable Dto1 val1, @Nullable Dto1 val2) {
    }

    public void toBeInvoked0() {
        // 引数も戻り値もない例。
    }

    public long toBeInvoked1(long a, long b) {
        return a + b;
    }

    public @Nullable Long toBeInvoked2(@Nullable Long a, @Nullable Long b) {
        return a == null || b == null ? null : a + b;
    }

    public LocalDateTime toBeInvoked3(LocalDate dt, LocalTime tm) {
        return LocalDateTime.of(dt, tm);
    }

    public @Nullable Dto1 toBeInvoked4(@Nullable Dto1 a, @Nullable Dto1 b) {
        return a == null || b == null ? null
                : new Dto1(toBeInvoked2(a.val1(), b.val1()), toBeInvoked2(a.val2(), b.val2()));
    }

    public @Nullable Dto2 toBeInvoked5(@Nullable Dto2 a, @Nullable Dto2 b) {
        return a == null || b == null ? null
                : new Dto2(toBeInvoked4(a.val1(), b.val1()), toBeInvoked4(a.val2(), b.val2()));
    }

    public long toBeInvoked6(long a, long b) {
        return a - b;
    }

    /** もう一方のオーバーロードと結果を区別できるよう、逆に引く。 */
    public int toBeInvoked6(int a, int b) {
        return b - a;
    }

    public void toBeInvoked7(String message) {
        throw new IllegalStateException(message, new IllegalArgumentException("原因: " + message));
    }

    public Integer toBeStubbed1(Integer p1, Integer p2) {
        return p1 + p2;
    }

    public BigDecimal toBeStubbed1(BigDecimal p1, BigDecimal p2) {
        return p1.add(p2);
    }

    public LocalDateTime toBeStubbed2(LocalDate p1, LocalTime p2) {
        return LocalDateTime.of(p1, p2);
    }
}
