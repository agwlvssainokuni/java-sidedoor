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

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cherry.sidedoor.demo.shop.external.AlreadyBookedException;
import cherry.sidedoor.demo.shop.external.DuplicatePaymentException;
import cherry.sidedoor.demo.shop.service.AlreadyShippedException;
import cherry.sidedoor.demo.shop.service.NotFoundException;
import cherry.sidedoor.demo.shop.service.OutOfStockException;

/** 注文のシナリオの業務上の失敗を、{@link ProblemDetail} にする。 */
@RestControllerAdvice(basePackages = "cherry.sidedoor.demo.shop.web")
public class ShopExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler({ OutOfStockException.class, DuplicatePaymentException.class, AlreadyShippedException.class,
            AlreadyBookedException.class })
    public ProblemDetail conflict(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    /** 元のメッセージには SQL が含まれるので、応答には出さない。 */
    @ExceptionHandler(DuplicateKeyException.class)
    public ProblemDetail duplicateKey(DuplicateKeyException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "注文番号が重複しています");
    }
}
