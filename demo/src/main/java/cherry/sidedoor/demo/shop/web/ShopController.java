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

package cherry.sidedoor.demo.shop.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cherry.sidedoor.demo.shop.admin.ShopAdmin;
import cherry.sidedoor.demo.shop.admin.ShopSnapshot;

/** 画面のための、在庫と注文の一覧と、初期の状態への復帰。スタブも記録も通らない。 */
@RestController
@RequestMapping("/api/shop")
public class ShopController {

    private final ShopAdmin shopAdmin;

    public ShopController(ShopAdmin shopAdmin) {
        this.shopAdmin = shopAdmin;
    }

    @GetMapping
    public ShopSnapshot snapshot() {
        return shopAdmin.snapshot();
    }

    @PostMapping("/reset")
    public ShopSnapshot reset() {
        shopAdmin.reset();
        return shopAdmin.snapshot();
    }
}
