package cherry.sidedoor.web;

import java.io.IOException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import cherry.sidedoor.SidedoorException;

/** 受け付けない要求を、対象アプリの処理(CORS のフィルタや認証など)に入る前に拒否する。 */
public class RequestGuardFilter implements Filter {

    private final RequestGuard guard;

    private final ApiJson json;

    public RequestGuardFilter(RequestGuard guard, ApiJson json) {
        this.guard = guard;
        this.json = json;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        try {
            guard.verify((HttpServletRequest) request);
        } catch (SidedoorException e) {
            json.write((HttpServletResponse) response, e.code().status(), json.format(ErrorView.of(e)));
            return;
        }
        chain.doFilter(request, response);
    }
}
