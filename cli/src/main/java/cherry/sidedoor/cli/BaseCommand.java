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

import java.util.concurrent.Callable;

import org.jspecify.annotations.Nullable;

import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;
import tools.jackson.databind.JsonNode;

/** 各コマンドの共通部分。共通オプションは根のコマンドが持つ。 */
abstract class BaseCommand implements Callable<Integer> {

    /** picocli が実行前に必ず入れる。 */
    @SuppressWarnings("NullAway.Init")
    @Spec
    CommandSpec spec;

    SidedoorCli root() {
        return (SidedoorCli) spec.root().userObject();
    }

    Settings settings() {
        try {
            return root().settings();
        } catch (IllegalArgumentException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
    }

    /** 失敗した応答を示し、終了コードを返す。 */
    int fail(Settings settings, Api.Reply reply) {
        if (settings.json()) {
            // 失敗しても、標準出力は1つの JSON 文書にする。応答の本文がなければ、error だけの文書にする。
            root().printJson(reply.body() != null ? reply.body() : error(reply.error()));
        }
        root().err().println("エラー: " + String.join("\n  ", Render.failure(reply)).replaceFirst("^error: ", ""));
        return 1;
    }

    /** API の応答によらない失敗を示し、終了コードを返す。 */
    int fail(Settings settings, String message) {
        if (settings.json()) {
            root().printJson(error(message));
        }
        root().err().println("エラー: " + message);
        return 1;
    }

    private static JsonNode error(@Nullable String message) {
        return Json.MAPPER.createObjectNode().put("error", message);
    }
}
