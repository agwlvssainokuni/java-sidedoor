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

import cherry.sidedoor.demo.shop.repository.Staff;
import cherry.sidedoor.demo.shop.repository.StaffRepository;

/** 操作する人の業務。 */
@Service
public class StaffService {

    private final StaffRepository staffRepository;

    public StaffService(StaffRepository staffRepository) {
        this.staffRepository = staffRepository;
    }

    /** 操作する人を得る。 */
    public Staff require(String staffId) {
        return staffRepository.findById(staffId)
                .orElseThrow(() -> new UnknownStaffException("操作する人が確かめられません: " + staffId));
    }
}
