package dev.apna.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.WebFilter;

@SpringBootApplication
public class Gateway {
    public static void main(String[] args) {
        SpringApplication.run(Gateway.class, args);
    }

    @Bean
    WebFilter requireIdentity() {
        // M2 replaces this deny-by-default gate with access token verification.
        return (exchange, chain) -> {
            var request = exchange.getRequest();
            var path = request.getPath().value();
            if (path.startsWith("/api/") && !path.equals("/api/v1/auth/google")) {
                exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                return exchange.getResponse().setComplete();
            }
            return chain.filter(exchange);
        };
    }
}
