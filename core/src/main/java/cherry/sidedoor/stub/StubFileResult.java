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

import java.nio.file.Path;

import org.jspecify.annotations.Nullable;

/**
 * スクリプトファイル1件の登録結果。
 *
 * @param className 親ディレクトリ名で指定されたクラス名
 * @param method ファイル名で指定されたメソッド
 * @param name ファイル名で指定されたスタブの名前。なければ空文字
 * @param error 登録に失敗した原因か、同じスタブを指すファイルが先にあって、それを置き換えたこと。成功したときは null
 */
public record StubFileResult(Path file, String className, String method, String name, @Nullable Throwable error) {

    public boolean succeeded() {
        return error == null;
    }
}
