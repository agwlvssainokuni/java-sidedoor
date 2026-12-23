package cherry.sidedoor;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** 操作を実行できなかったことを表す例外。 */
public class SidedoorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode code;

    private final transient List<String> candidates;

    public SidedoorException(ErrorCode code, String message) {
        this(code, message, List.of(), null);
    }

    public SidedoorException(ErrorCode code, String message, @Nullable Throwable cause) {
        this(code, message, List.of(), cause);
    }

    public SidedoorException(ErrorCode code, String message, List<String> candidates) {
        this(code, message, candidates, null);
    }

    private SidedoorException(ErrorCode code, String message, List<String> candidates, @Nullable Throwable cause) {
        super(message, cause);
        this.code = code;
        this.candidates = List.copyOf(candidates);
    }

    public ErrorCode code() {
        return code;
    }

    /** 1つに決まらなかったときの候補。それ以外は空。 */
    public List<String> candidates() {
        return candidates;
    }
}
