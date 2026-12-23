package cherry.sidedoor.console;

import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RelayConfig {

    /** HTTP/1.1 固定(h2c の Upgrade を送らない)。リダイレクトは追わない。 */
    @Bean
    HttpClient backendClient(ConsoleProperties properties) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(properties.connectTimeout())
                .build();
    }
}
