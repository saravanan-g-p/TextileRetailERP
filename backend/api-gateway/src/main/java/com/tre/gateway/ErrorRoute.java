package com.tre.gateway;

import jakarta.servlet.RequestDispatcher;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Servlet error dispatches (for example a 403 from the CSRF filter) must be answered by the gateway
 * itself; without this route the catch-all frontend route would proxy {@code /error} to the web host.
 */
@Configuration(proxyBeanMethods = false)
class ErrorRoute {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    RouterFunction<ServerResponse> gatewayErrorRoute() {
        return RouterFunctions.route().route(r -> r.path().equals("/error"), request -> {
            Object code = request.attribute(RequestDispatcher.ERROR_STATUS_CODE).orElse(500);
            int status = code instanceof Integer i ? i : 500;
            Throwable error = (Throwable) request.attribute(RequestDispatcher.ERROR_EXCEPTION).orElse(null);
            if (upstreamUnavailable(error)) {
                // Proxy routes are functional handlers, so controller advice never sees these; answer them here.
                return ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body(Map.of("type", "https://errors.tre.local/GW-503-UPSTREAM", "title", "Service Unavailable",
                                "status", 503, "detail", "The service is not available right now. Please try again in a moment.",
                                "code", "GW-503-UPSTREAM", "correlationId", String.valueOf(MDC.get("correlationId"))));
            }
            HttpStatus hs = HttpStatus.resolve(status) == null ? HttpStatus.INTERNAL_SERVER_ERROR : HttpStatus.resolve(status);
            Map<String, Object> body = new LinkedHashMap<>();
            String problem = status == 403 ? "GW-403-FORBIDDEN" : "GW-" + status;
            body.put("type", "https://errors.tre.local/" + problem);
            body.put("title", hs.getReasonPhrase());
            body.put("status", status);
            body.put("detail", status == 403
                    ? "The request was refused. Reload the page and try again." : hs.getReasonPhrase());
            body.put("code", problem);
            body.put("correlationId", MDC.get("correlationId"));
            return ServerResponse.status(hs).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
        }).build();
    }

    /** No registered instance (503 from the load balancer), refused connection or timeout. */
    static boolean upstreamUnavailable(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof org.springframework.web.client.HttpStatusCodeException h && h.getStatusCode().value() == 503) {
                return true;
            }
            if (t instanceof org.springframework.web.client.ResourceAccessException || t instanceof java.net.ConnectException
                    || t instanceof java.net.http.HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
