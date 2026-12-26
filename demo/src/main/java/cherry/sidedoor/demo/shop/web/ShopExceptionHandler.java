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

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cherry.sidedoor.demo.shop.external.AlreadyBookedException;
import cherry.sidedoor.demo.shop.external.AlreadyRefundedException;
import cherry.sidedoor.demo.shop.external.DuplicatePaymentException;
import cherry.sidedoor.demo.shop.service.AlreadyCancelledException;
import cherry.sidedoor.demo.shop.service.AlreadyShippedException;
import cherry.sidedoor.demo.shop.service.NotFoundException;
import cherry.sidedoor.demo.shop.service.OutOfStockException;
import cherry.sidedoor.demo.shop.service.UnknownStaffException;

/** 注文のシナリオの業務上の失敗を、{@link ProblemDetail} にする。 */
@RestControllerAdvice(basePackages = "cherry.sidedoor.demo.shop.web")
public class ShopExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(UnknownStaffException.class)
    public ProblemDetail unauthorized(UnknownStaffException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage());
    }

    @ExceptionHandler({ OutOfStockException.class, DuplicatePaymentException.class, AlreadyShippedException.class,
            AlreadyBookedException.class, AlreadyCancelledException.class, AlreadyRefundedException.class })
    public ProblemDetail conflict(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    /** 元のメッセージには SQL が含まれるので、応答には出さない。 */
    @ExceptionHandler(DuplicateKeyException.class)
    public ProblemDetail duplicateKey(DuplicateKeyException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "注文番号が重複しています");
    }

    /** 要求の確認の失敗を、理由を並べて返す。並びは、項目の宣言の順、同じ項目の中では理由の順で、いつも同じにする。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail invalid(MethodArgumentNotValidException e) {
        List<String> fields = Arrays.stream(e.getParameter().getParameterType().getRecordComponents())
                .map(component -> component.getName()).toList();
        String detail = e.getBindingResult().getFieldErrors().stream()
                .sorted(Comparator.comparingInt((FieldError error) -> fields.indexOf(error.getField()))
                        .thenComparing(error -> String.valueOf(error.getDefaultMessage())))
                .map(error -> String.valueOf(error.getDefaultMessage())).distinct()
                .collect(Collectors.joining("。"));
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }
}
