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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import cherry.sidedoor.resolve.MethodNotation;
import cherry.sidedoor.resolve.MethodResolver;

/**
 * 登録済みのスタブを、{@code <クラスの完全修飾名>/<メソッド>.js}(名前があれば {@code <メソッド>@<名前>.js})を項目とする ZIP にまとめる。
 * 展開したディレクトリは、{@link StubFileLoader} でそのまま読み戻せる。
 */
public final class StubArchive {

    private StubArchive() {
    }

    /**
     * ZIP を作る。項目の順は、渡されたスタブの順のまま。
     *
     * @param stubs 登録済みのスタブ
     */
    public static byte[] create(List<Stub> stubs) throws IOException {
        // メソッドの表記は、同じクラスの候補の中での重複で決まる。クラスごとに1度だけ求める。
        Map<Class<?>, Function<Method, String>> displays = new HashMap<>();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (Stub stub : stubs) {
                String method = displays
                        .computeIfAbsent(stub.type(), type -> MethodNotation.display(MethodResolver.candidates(type)))
                        .apply(stub.method());
                zip.putNextEntry(new ZipEntry(stub.className() + "/" + new StubFileName(method, stub.name()) + ".js"));
                zip.write(stub.script().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
