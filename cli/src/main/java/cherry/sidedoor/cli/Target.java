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

package cherry.sidedoor.cli;

import java.util.LinkedHashMap;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * スタブの対象。
 *
 * @param method メソッドの指定。応答から得たものは正規の表記なので、ファイル名の書き方によらず比べられる
 * @param name 同じメソッドのほかのスタブと区別する名前。なければ空文字
 */
record Target(String className, String method, String name) {

    static Target of(ScriptFile file) {
        return new Target(file.className(), file.method(), file.name());
    }

    /** @param stub 応答の中のスタブ */
    static Target of(JsonNode stub) {
        return new Target(stub.path("className").asString(), stub.path("method").asString(),
                stub.path("name").asString());
    }

    Map<String, String> query() {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("className", className);
        q.put("method", method);
        if (!name.isEmpty()) {
            q.put("name", name);
        }
        return q;
    }

    /** 名前があれば、{@code @名前} を付ける。ファイル名も同じ形にする。 */
    static String named(String method, String name) {
        return name.isEmpty() ? method : method + "@" + name;
    }

    @Override
    public String toString() {
        return className + "#" + named(method, name);
    }
}
