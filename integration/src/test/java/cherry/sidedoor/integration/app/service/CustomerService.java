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

import java.time.LocalDate;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerJdbcRepository;
import cherry.sidedoor.integration.app.domain.CustomerRepository;

@Service
@Transactional
public class CustomerService {

    public record Registration(Long id, String name) {
    }

    private final CustomerRepository customers;

    private final CustomerJdbcRepository customerJdbc;

    public CustomerService(CustomerRepository customers, CustomerJdbcRepository customerJdbc) {
        this.customers = customers;
        this.customerJdbc = customerJdbc;
    }

    /** 顧客を登録する。同じ名前の顧客がいれば、一意制約の違反で失敗する。 */
    public Registration register(String name) {
        Customer customer = customers.save(new Customer(name, LocalDate.now(ZoneId.systemDefault())));
        return new Registration(customer.getId(), customer.getName());
    }

    /** 顧客を JDBC で登録する。同じ名前の顧客がいれば、トランザクションの確定を待たず、その場で失敗する。 */
    public int registerByJdbc(String name) {
        return customerJdbc.insert(name, LocalDate.now(ZoneId.systemDefault()));
    }
}
