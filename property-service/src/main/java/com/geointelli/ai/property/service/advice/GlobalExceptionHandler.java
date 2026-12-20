package com.geointelli.ai.property.service.advice;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.geointelli.ai.property.service.exception.AmbiguousFolioException;
import com.geointelli.ai.property.service.exception.ImageDownloadException;
import com.geointelli.ai.property.service.exception.ImageStorageException;
import com.geointelli.ai.property.service.exception.base.ResourceNotFoundException;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * Turns exceptions into {@link ApiError} responses. The 400, 404 and {@link
 * org.springframework.web.server.ResponseStatusException} messages are written for the caller and returned as they are.
 * An unexpected error (500) never returns its exception text, which can hold SQL, table, column and constraint names
 * or data values: the caller gets a generic message with a short reference, and the server log gets the same reference
 * with the full stack trace.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** The message of every 500, followed by the reference that finds the error in the server log. */
    static final String INTERNAL_ERROR_MESSAGE = "Something went wrong. Reference: ";

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(ApiError.builder()
                        .status(404)
                        .error("Not Found")
                        .message(ex.getMessage())
                        .timestamp(Instant.now())
                        .build());
    }

    /** A folio asked for without a town exists in several towns of the county (SCRUM-226): 409 with the towns. */
    @ExceptionHandler(AmbiguousFolioException.class)
    public ResponseEntity<ApiError> handleAmbiguousFolio(AmbiguousFolioException ex) {
        return ResponseEntity
                .status(HttpStatus.CONFLICT)
                .body(ApiError.builder()
                        .status(409)
                        .error("Conflict")
                        .message(ex.getMessage())
                        .timestamp(Instant.now())
                        .build());
    }

    @ExceptionHandler(ImageStorageException.class)
    public ResponseEntity<ApiError> handleImageStorage(ImageStorageException ex, HttpServletRequest request) {
        return internalError("Image Storage Error", ex, request);
    }

    @ExceptionHandler(ImageDownloadException.class)
    public ResponseEntity<ApiError> handleImageDownload(ImageDownloadException ex, HttpServletRequest request) {
        return internalError("Image Download Error", ex, request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiError.builder()
                        .status(400)
                        .error("Bad Request")
                        .message(ex.getMessage())
                        .timestamp(Instant.now())
                        .build());
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleInvalidParameterType(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex) {
        return handleBadRequest(new IllegalArgumentException(ex.getName() + ": invalid value"));
    }

    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    public ResponseEntity<ApiError> handleMissingParameter(
            org.springframework.web.bind.MissingServletRequestParameterException ex) {
        return handleBadRequest(new IllegalArgumentException(ex.getParameterName() + " is required"));
    }

    @ExceptionHandler(org.springframework.validation.BindException.class)
    public ResponseEntity<ApiError> handleInvalidParameters(org.springframework.validation.BindException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + (error.isBindingFailure()
                        ? "invalid value" : error.getDefaultMessage()))
                .collect(java.util.stream.Collectors.joining("; "));
        return handleBadRequest(new IllegalArgumentException(message.isEmpty() ? "Invalid parameters" : message));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleInvalidBody(
            org.springframework.http.converter.HttpMessageNotReadableException ex) {
        return handleBadRequest(new IllegalArgumentException("Invalid JSON body or unsupported field value"));
    }

    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<ApiError> handleResponseStatus(
            org.springframework.web.server.ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(ApiError.builder()
                .status(ex.getStatusCode().value())
                .error(ex.getStatusCode().toString())
                .message(ex.getReason())
                .timestamp(Instant.now())
                .build());
    }

    /** A path that no endpoint serves (for example an unknown sub-path under an allowed prefix): 404, not 500. */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoRoute(org.springframework.web.servlet.resource.NoResourceFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiError.builder()
                .status(404)
                .error("Not Found")
                .message("No endpoint for this path")
                .timestamp(Instant.now())
                .build());
    }

    /** An existing path called with a method it does not support: 405 with the Allow header, not 500. */
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotAllowed(
            org.springframework.web.HttpRequestMethodNotSupportedException ex) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .headers(ex.getHeaders())
                .body(ApiError.builder()
                        .status(405)
                        .error("Method Not Allowed")
                        .message(ex.getMethod() + " is not supported for this path")
                        .timestamp(Instant.now())
                        .build());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleGeneric(Exception ex, HttpServletRequest request) {
        return internalError("Internal Server Error", ex, request);
    }

    /**
     * A 500 that hides the cause from the caller: logs the exception with a new reference and its stack trace, and
     * returns only the generic message and that reference. The log names the method and path, never the query string
     * (it can hold personal data).
     */
    private ResponseEntity<ApiError> internalError(String error, Exception ex, HttpServletRequest request) {
        String reference = UUID.randomUUID().toString().substring(0, 8);
        log.error("Unexpected error, reference {}: {} {}", reference, request.getMethod(), request.getRequestURI(), ex);
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.builder()
                        .status(500)
                        .error(error)
                        .message(INTERNAL_ERROR_MESSAGE + reference)
                        .timestamp(Instant.now())
                        .build());
    }
}
