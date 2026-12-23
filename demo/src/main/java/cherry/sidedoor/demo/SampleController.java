package cherry.sidedoor.demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** スタブの効果を外から確かめるために、{@link SampleService} を公開する。 */
@RestController
@RequestMapping("/api/sample")
public class SampleController {

    private final SampleService sampleService;

    public SampleController(SampleService sampleService) {
        this.sampleService = sampleService;
    }

    @GetMapping("/stubbed1/int")
    public @Nullable Integer stubbed1(@RequestParam Integer p1, @RequestParam Integer p2) {
        return sampleService.toBeStubbed1(p1, p2);
    }

    @GetMapping("/stubbed1/decimal")
    public @Nullable BigDecimal stubbed1(@RequestParam BigDecimal p1, @RequestParam BigDecimal p2) {
        return sampleService.toBeStubbed1(p1, p2);
    }

    @GetMapping("/stubbed2")
    public @Nullable LocalDateTime stubbed2(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate p1,
            @RequestParam @DateTimeFormat(iso = ISO.TIME) LocalTime p2) {
        return sampleService.toBeStubbed2(p1, p2);
    }
}
