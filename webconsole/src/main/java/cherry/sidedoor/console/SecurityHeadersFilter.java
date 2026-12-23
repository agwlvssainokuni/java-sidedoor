package cherry.sidedoor.console;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * セキュリティヘッダを付ける。Spring Security より前に置き、静的配信・中継・
 * 認証失敗・ファイアウォールの拒否・エラー画面のすべてに付ける。
 */
final class SecurityHeadersFilter extends OncePerRequestFilter {

    // 画面は CodeMirror が実行時に style 要素を挿入するため、style-src は 'unsafe-inline' が必要。script は自身のみ。
    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; font-src 'self' data:; connect-src 'self'; "
            + "frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'";

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        // エラー画面への内部転送でヘッダが落ちても付け直す。
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", CSP);
        chain.doFilter(request, response);
    }
}
