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

package cherry.sidedoor.demo.shop.service;

import org.springframework.stereotype.Service;

import cherry.sidedoor.demo.shop.repository.Customer;
import cherry.sidedoor.demo.shop.repository.CustomerRepository;

/** 顧客の業務。 */
@Service
public class CustomerService {

    private final CustomerRepository customerRepository;

    public CustomerService(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    /** 顧客を得る。 */
    public Customer require(String customerId) {
        return customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("顧客が見つかりません: " + customerId));
    }
}
