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

package cherry.sidedoor.console;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 画面に、どの対象アプリにつながっているかを示す。対象アプリごとに Web コンソールを起動するので、見分けが付くようにする。 */
@RestController
class TargetController {

    private final Target target;

    TargetController(ConsoleProperties console) {
        this.target = new Target(console.backendBase(), TargetController.class.getPackage().getImplementationVersion());
    }

    /**
     * @param url 対象アプリの URL。設定で、ユーザー情報を含むものは断っている
     * @param version この Web コンソールの版。jar から動いていなければ(版が分からなければ)null
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Target(String url, @Nullable String version) {
    }

    @GetMapping("/console/target")
    ResponseEntity<Target> target() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(target);
    }
}
