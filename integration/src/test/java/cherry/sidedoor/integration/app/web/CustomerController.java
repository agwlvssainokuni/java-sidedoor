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

package cherry.sidedoor.integration.app.web;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cherry.sidedoor.integration.app.service.CustomerImportService;
import cherry.sidedoor.integration.app.service.CustomerService;
import cherry.sidedoor.integration.app.service.CustomerService.Registration;
import cherry.sidedoor.integration.app.service.EnrollmentService;

@RestController
@RequestMapping("/api/customers/{name}")
public class CustomerController {

    private final CustomerService customerService;

    private final EnrollmentService enrollmentService;

    private final CustomerImportService importService;

    public CustomerController(CustomerService customerService, EnrollmentService enrollmentService,
            CustomerImportService importService) {
        this.customerService = customerService;
        this.enrollmentService = enrollmentService;
        this.importService = importService;
    }

    @PostMapping
    public Registration register(@PathVariable String name) {
        return customerService.register(name);
    }

    @PostMapping("/jdbc")
    public int registerByJdbc(@PathVariable String name) {
        return customerService.registerByJdbc(name);
    }

    @PostMapping("/trial")
    public Registration tryRegister(@PathVariable String name) {
        return customerService.tryRegister(name);
    }

    @PostMapping("/trial/without-transaction")
    public Registration tryRegisterWithoutTransaction(@PathVariable String name) {
        return customerService.tryRegisterWithoutTransaction(name);
    }

    @PostMapping("/import")
    public Registration importCustomer(@PathVariable String name) {
        return importService.importCustomer(name);
    }

    /** 読み取り専用のトランザクションで調べてから登録する。調べた結果は使わない。 */
    @PostMapping("/import/checked")
    public Registration importChecked(@PathVariable String name) {
        customerService.exists(name);
        importService.canImport(name);
        return importService.importCustomer(name);
    }

    @PostMapping("/import/trial")
    public Registration tryImportCustomer(@PathVariable String name) {
        return importService.tryImportCustomer(name);
    }

    @PostMapping("/enrollment/together")
    public Registration enrollTogether(@PathVariable String name) {
        return enrollmentService.enrollTogether(name);
    }

    @PostMapping("/enrollment/separately")
    public Registration enrollSeparately(@PathVariable String name) {
        return enrollmentService.enrollSeparately(name);
    }
}
