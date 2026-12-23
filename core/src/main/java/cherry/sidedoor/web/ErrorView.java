package cherry.sidedoor.web;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import cherry.sidedoor.ErrorCode;
import cherry.sidedoor.SidedoorException;

/** エラーの応答。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record ErrorView(ErrorCode code, String message, @Nullable List<String> candidates,
        @Nullable ExceptionView exception) {

    static ErrorView of(SidedoorException e) {
        return new ErrorView(e.code(), String.valueOf(e.getMessage()), e.candidates().isEmpty() ? null : e.candidates(),
                e.getCause() == null ? null : ExceptionView.of(e.getCause()));
    }

    static ErrorView ofUnexpected(Throwable e) {
        return new ErrorView(ErrorCode.INTERNAL_ERROR,
                "想定外の例外が発生しました: %s: %s".formatted(e.getClass().getName(), ExceptionView.messageOf(e)), null,
                ExceptionView.of(e));
    }
}
