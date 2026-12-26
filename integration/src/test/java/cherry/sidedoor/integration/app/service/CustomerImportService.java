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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import cherry.sidedoor.integration.app.domain.Customer;
import cherry.sidedoor.integration.app.domain.CustomerRepository;
import cherry.sidedoor.integration.app.service.CustomerService.Registration;

/** 顧客を取り込む。{@code @Transactional} を使わず、更新の部分だけをトランザクションにする。 */
@Service
public class CustomerImportService {

    private final CustomerRepository customers;

    private final TransactionTemplate transaction;

    private final TransactionTemplate readOnly;

    public CustomerImportService(CustomerRepository customers, PlatformTransactionManager transactionManager) {
        this.customers = customers;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /** 顧客を登録する。同じ名前の顧客がいれば、一意制約の違反で失敗する。 */
    public Registration importCustomer(String name) {
        return transaction.execute(_ -> save(name));
    }

    /** 読み取り専用のトランザクションだけを使う。 */
    public boolean canImport(String name) {
        return Boolean.TRUE.equals(readOnly.execute(_ -> customers.findByName(name).isEmpty()));
    }

    /** 顧客を登録できるかを試す。更新は、自分で取り消す。 */
    public Registration tryImportCustomer(String name) {
        return transaction.execute(status -> {
            status.setRollbackOnly();
            return save(name);
        });
    }

    private Registration save(String name) {
        Customer customer = customers.saveAndFlush(new Customer(name, LocalDate.now(ZoneId.systemDefault())));
        return new Registration(customer.getId(), customer.getName());
    }
}
