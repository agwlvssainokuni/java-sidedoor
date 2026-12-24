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

import java.util.List;

/**
 * 記録した呼出しと同じ結果になる、スタブのスクリプト。
 *
 * @param notes 記録と同じにならない点と、そのままでは使えない理由。空なら、同じ結果になることを確かめてある
 */
public record StubScript(String className, String method, String script, List<String> notes) {
}
