package com.tre.commons.error;

import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Expected business failure. Rendered as RFC 9457 Problem Details with a stable
 * {@code code} such as {@code INV-409-INSUFFICIENT-STOCK}. The message is shown to users,
 * so it must not contain internal details.
 */
public class BusinessException extends RuntimeException {

    private final String code;
    private final HttpStatus status;
    private final transient Map<String, Object> properties;

    public BusinessException(HttpStatus status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public BusinessException(HttpStatus status, String code, String message, Map<String, Object> properties) {
        super(message);
        this.status = status;
        this.code = code;
        this.properties = properties == null ? Map.of() : Map.copyOf(properties);
    }

    public static BusinessException notFound(String code, String message) {
        return new BusinessException(HttpStatus.NOT_FOUND, code, message);
    }

    public static BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }

    public static BusinessException unprocessable(String code, String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    public static BusinessException forbidden(String code, String message) {
        return new BusinessException(HttpStatus.FORBIDDEN, code, message);
    }

    public static BusinessException badRequest(String code, String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, code, message);
    }

    public String getCode() {
        return code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public Map<String, Object> getProperties() {
        return properties;
    }
}
