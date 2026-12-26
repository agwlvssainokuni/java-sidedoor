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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.servlet.HandlerInterceptor;

import cherry.sidedoor.demo.shop.service.StaffService;

/**
 * 注文と出荷の前に、操作する人を確かめる。ログインの代わり。
 *
 * <p>要求ヘッダ {@value #HEADER} がなければ、何もしない。
 */
public class StaffInterceptor implements HandlerInterceptor {

    public static final String HEADER = "X-Staff-Id";

    private final StaffService staffService;

    public StaffInterceptor(StaffService staffService) {
        this.staffService = staffService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String staffId = request.getHeader(HEADER);
        if (staffId != null) {
            staffService.require(staffId);
        }
        return true;
    }
}
