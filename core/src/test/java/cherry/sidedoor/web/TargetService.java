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

package cherry.sidedoor.web;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import jakarta.servlet.http.HttpServletRequest;

import com.fasterxml.jackson.annotation.JsonRawValue;

/** API から呼び出される、対象アプリの Bean。 */
public class TargetService {

    public record Dto(Long userId, LocalDateTime createdAt, BigDecimal amount) {
    }

    public static class Node {

        public Node getSelf() {
            return this;
        }

        @Override
        public String toString() {
            return "Node!";
        }
    }

    public static class Broken {

        public String getValue() {
            throw new IllegalStateException("getter");
        }

        @Override
        public String toString() {
            throw new IllegalStateException("toString");
        }
    }

    public static class Empty {
    }

    /** 壊れた JSON の列をそのまま出力する、よくある書き方。 */
    public record RawColumn(@JsonRawValue String json) {
    }

    public static class BrokenMessageException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        @Override
        public String getMessage() {
            throw new IllegalStateException("getMessage");
        }
    }

    public static class PerRequest {

        private final HttpServletRequest request;

        public PerRequest(HttpServletRequest request) {
            this.request = request;
        }

        public String path() {
            return request.getRequestURI();
        }
    }

    public static class Types {

        public static class Same {
        }
    }

    public static class OtherTypes {

        public static class Same {
        }
    }

    public static class Item {
    }

    /** 総称型の引数を持つ親。 */
    public static class GenericBase<T, ID> {

        public void find(ID id) {
        }

        public void saveAll(T[] items) {
        }

        public void mixed(T item, String note) {
        }

        public void listed(List<T> items) {
        }

        public List<T> all() {
            return List.of();
        }

        public void plain(String note) {
        }
    }

    public static class ItemRepository extends GenericBase<Item, Long> {
    }

    public long add(long a, long b) {
        return a + b;
    }

    public int add(int a, int b) {
        return a + b;
    }

    public Object echo(Object value) {
        return value;
    }

    public void nothing() {
    }

    public CompletableFuture<Long> addLater(long a, long b) {
        return CompletableFuture.supplyAsync(() -> Math.addExact(a, b));
    }

    public Dto dto() {
        return new Dto(9007199254740993L, LocalDateTime.of(2026, 1, 2, 3, 4, 5), new BigDecimal("1.10"));
    }

    public Map<String, BigDecimal> decimals() {
        return Map.of("a", new BigDecimal("12345678901234567890.1234567890"));
    }

    public Object cycle() {
        return new Node();
    }

    public Object listCycle() {
        List<Object> list = new ArrayList<>();
        list.add(Map.of("list", list));
        return list;
    }

    public Object broken() {
        return new Broken();
    }

    public Object empty() {
        return new Empty();
    }

    public String loneSurrogate() {
        return "\ud800x";
    }

    public void throwing() {
        IllegalArgumentException cause = new IllegalArgumentException("cause");
        IllegalStateException e = new IllegalStateException("thrown", cause);
        cause.initCause(e);
        throw e;
    }

    public Object raw(String json) {
        return new RawColumn(json);
    }

    public Object hugeNumber() {
        return BigInteger.TEN.pow(5000);
    }

    public void throwingBrokenMessage() {
        throw new BrokenMessageException();
    }

    public void same(Types.Same a) {
    }

    public void same(OtherTypes.Same a) {
    }
}
