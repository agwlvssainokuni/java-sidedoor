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

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import cherry.sidedoor.demo.shop.service.StaffService;

/** 注文と出荷の前に、操作する人を確かめる処理を登録する。 */
@Configuration
public class ShopWebConfig implements WebMvcConfigurer {

    private final StaffService staffService;

    public ShopWebConfig(StaffService staffService) {
        this.staffService = staffService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new StaffInterceptor(staffService)).addPathPatterns("/api/orders/**",
                "/api/shipments/**");
    }
}
