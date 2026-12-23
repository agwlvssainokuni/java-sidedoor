package cherry.sidedoor.web;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

    public static class Types {

        public static class Same {
        }
    }

    public static class OtherTypes {

        public static class Same {
        }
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

    public void same(Types.Same a) {
    }

    public void same(OtherTypes.Same a) {
    }
}
