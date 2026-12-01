package com.tre.commons.error;

import com.tre.commons.web.CorrelationId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.context.request.WebRequest;
import org.springframework.http.HttpHeaders;

/**
 * Renders every error as RFC 9457 Problem Details with {@code code} and {@code correlationId}.
 * Internal details (SQL, stack traces) are logged, never returned.
 */
@RestControllerAdvice
public class ProblemDetailsAdvice extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemDetailsAdvice.class);
    private static final String TYPE_BASE = "https://errors.tre.local/";

    private final ConstraintMessages constraintMessages;

    public ProblemDetailsAdvice(ConstraintMessages constraintMessages) {
        this.constraintMessages = constraintMessages;
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ProblemDetail> business(BusinessException ex, HttpServletRequest request) {
        ProblemDetail pd = problem(ex.getStatus(), ex.getCode(), ex.getMessage(), request);
        ex.getProperties().forEach(pd::setProperty);
        if (ex.getStatus().is5xxServerError()) {
            log.warn("event.action=dependency.unavailable code={} detail={}", ex.getCode(), ex.getMessage(), ex.getCause());
        }
        return ResponseEntity.status(ex.getStatus()).body(pd);
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    ResponseEntity<ProblemDetail> denied(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem(HttpStatus.FORBIDDEN, "SEC-403-FORBIDDEN",
                "You do not have permission for this action.", request));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ProblemDetail> constraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "VAL-400-INVALID", "The request has invalid fields.", request);
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getConstraintViolations().forEach(v -> errors.add(Map.of(
                "field", String.valueOf(v.getPropertyPath()), "message", v.getMessage())));
        pd.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(pd);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> integrity(DataIntegrityViolationException ex, HttpServletRequest request) {
        String raw = ex.getMostSpecificCause().getMessage();
        ConstraintMessages.Entry entry = constraintMessages.find(raw);
        log.info("event.action=db.constraint-violation detail={}", raw);
        if (entry != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(problem(HttpStatus.CONFLICT, entry.code(), entry.message(), request));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem(HttpStatus.CONFLICT, "DB-409-CONSTRAINT",
                "The change conflicts with existing data or a business rule.", request));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> stale(OptimisticLockingFailureException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem(HttpStatus.CONFLICT, "GEN-409-STALE",
                "Someone else changed this record. Reload and try again.", request));
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> lockTimeout(PessimisticLockingFailureException ex, HttpServletRequest request) {
        log.warn("event.action=db.lock-timeout", ex);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(problem(HttpStatus.SERVICE_UNAVAILABLE,
                "GEN-503-BUSY", "The record is busy. Please retry.", request));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
        log.error("event.action=request.failed correlationId={}", CorrelationId.current(), ex);
        return ResponseEntity.internalServerError().body(problem(HttpStatus.INTERNAL_SERVER_ERROR, "GEN-500",
                "Something went wrong. Quote the correlation id to support.", request));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request has invalid fields.");
        decorate(pd, "VAL-400-INVALID");
        List<Map<String, String>> errors = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            Map<String, String> e = new LinkedHashMap<>();
            e.put("field", fe.getField());
            e.put("message", fe.getDefaultMessage());
            errors.add(e);
        }
        ex.getBindingResult().getGlobalErrors().forEach(ge -> errors.add(Map.of("field", ge.getObjectName(),
                "message", String.valueOf(ge.getDefaultMessage()))));
        pd.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(pd);
    }

    /**
     * Unreadable JSON: name the field. Jackson 3 rejects a missing value for a primitive (boolean, int) field, so
     * clients must send every primitive field explicitly.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(org.springframework.http.converter.HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request body could not be read.");
        decorate(pd, "VAL-400-BODY");
        Throwable t = ex.getCause();
        while (t != null && !(t instanceof tools.jackson.core.JacksonException)) {
            t = t.getCause();
        }
        if (t instanceof tools.jackson.core.JacksonException je && je.getPath() != null && !je.getPath().isEmpty()) {
            StringBuilder field = new StringBuilder();
            for (var ref : je.getPath()) {
                if (ref.getPropertyName() != null) {
                    field.append(field.isEmpty() ? "" : ".").append(ref.getPropertyName());
                } else if (ref.getIndex() >= 0) {
                    field.append('[').append(ref.getIndex()).append(']');
                }
            }
            pd.setProperty("errors", List.of(Map.of("field", field.toString(), "message", "missing, null or wrong type")));
        }
        return ResponseEntity.badRequest().body(pd);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request has invalid parameters.");
        decorate(pd, "VAL-400-INVALID");
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(r -> r.getResolvableErrors().forEach(e -> errors.add(Map.of(
                "field", String.valueOf(r.getMethodParameter().getParameterName()),
                "message", String.valueOf(e.getDefaultMessage())))));
        pd.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(pd);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail pd
                && (pd.getProperties() == null || !pd.getProperties().containsKey("code"))) {
            String code = ex instanceof MissingRequestHeaderException mh && "Idempotency-Key".equalsIgnoreCase(mh.getHeaderName())
                    ? "IDEM-400-KEY-MISSING" : "GEN-" + statusCode.value();
            decorate(pd, code);
        }
        return response;
    }

    private ProblemDetail problem(HttpStatusCode status, String code, String detail, HttpServletRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setInstance(URI.create(request.getRequestURI()));
        decorate(pd, code);
        return pd;
    }

    private static void decorate(ProblemDetail pd, String code) {
        pd.setType(URI.create(TYPE_BASE + code));
        if (pd.getTitle() == null) {
            HttpStatus hs = HttpStatus.resolve(pd.getStatus());
            pd.setTitle(hs == null ? "Error" : hs.getReasonPhrase());
        }
        pd.setProperty("code", code);
        pd.setProperty("correlationId", CorrelationId.current());
    }
}
