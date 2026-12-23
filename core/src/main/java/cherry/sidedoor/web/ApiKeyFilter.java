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

/** 共有キーが正しくない要求を、対象アプリの処理に入る前に拒否する。 */
public class ApiKeyFilter implements Filter {

    private final ApiKey apiKey;

    private final ApiJson json;

    public ApiKeyFilter(ApiKey apiKey, ApiJson json) {
        this.apiKey = apiKey;
        this.json = json;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        try {
            apiKey.verify((HttpServletRequest) request);
        } catch (SidedoorException e) {
            json.write((HttpServletResponse) response, e.code().status(), json.format(ErrorView.of(e)));
            return;
        }
        chain.doFilter(request, response);
    }
}
