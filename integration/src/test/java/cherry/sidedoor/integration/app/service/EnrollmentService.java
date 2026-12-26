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

package cherry.sidedoor.integration.app.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.integration.app.service.CustomerService.Registration;

/** 顧客を登録できるかを試してから、続けて登録する。 */
@Service
@Transactional
public class EnrollmentService {

    private final CustomerService customerService;

    public EnrollmentService(CustomerService customerService) {
        this.customerService = customerService;
    }

    /** 同じトランザクションで試すので、試した分の取消しが全体に及び、確定に失敗する。 */
    public Registration enrollTogether(String name) {
        customerService.tryRegister(name);
        return customerService.register(name);
    }

    /** 別のトランザクションで試すので、試した分だけが取り消される。 */
    public Registration enrollSeparately(String name) {
        customerService.tryRegisterSeparately(name);
        return customerService.register(name);
    }
}
