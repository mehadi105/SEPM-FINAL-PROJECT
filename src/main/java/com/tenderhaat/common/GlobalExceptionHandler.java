package com.tenderhaat.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;

@RestControllerAdvice
public class GlobalExceptionHandler {

    public record Problem(Instant timestamp, int status, String error, String message, String path) {}

    private ResponseEntity<Problem> problem(HttpStatus status, String message, HttpServletRequest request) {
        return ResponseEntity.status(status)
            .body(new Problem(Instant.now(), status.value(), status.getReasonPhrase(), message, request.getRequestURI()));
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Problem> known(ApiException ex, HttpServletRequest req) {
        return problem(ex.getStatus(), ex.getMessage(), req);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Problem> invalid(MethodArgumentNotValidException ex, HttpServletRequest req) {
        String message = ex.getBindingResult().getFieldErrors().stream()
            .findFirst()
            .map(err -> err.getField() + ": " + err.getDefaultMessage())
            .orElse("Invalid input");
        return problem(HttpStatus.BAD_REQUEST, message, req);
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        MissingRequestHeaderException.class
    })
    public ResponseEntity<Problem> malformed(Exception ex, HttpServletRequest req) {
        return problem(HttpStatus.BAD_REQUEST, "Malformed request or missing required parameter", req);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Problem> unauthenticated(AuthenticationException ex, HttpServletRequest req) {
        return problem(HttpStatus.UNAUTHORIZED, "Authentication required", req);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Problem> denied(AccessDeniedException ex, HttpServletRequest req) {
        return problem(HttpStatus.FORBIDDEN, "Insufficient permissions", req);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Problem> notFound(NoResourceFoundException ex, HttpServletRequest req) {
        return problem(HttpStatus.NOT_FOUND, "Resource not found", req);
    }

    @ExceptionHandler({DataIntegrityViolationException.class, ObjectOptimisticLockingFailureException.class})
    public ResponseEntity<Problem> constraint(Exception ex, HttpServletRequest req) {
        return problem(HttpStatus.CONFLICT, "Conflicting or concurrently modified record", req);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Problem> unexpected(Exception ex, HttpServletRequest req) {
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error", req);
    }
}
