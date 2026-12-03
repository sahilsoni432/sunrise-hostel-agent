package com.sunrisehostel.concierge.web;

import com.sunrisehostel.concierge.session.ApprovalNotFoundException;
import com.sunrisehostel.concierge.session.InvalidMessageException;
import com.sunrisehostel.concierge.session.UnknownGuestException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

@RestControllerAdvice
public class ConciergeExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConciergeExceptionHandler.class);

    @ExceptionHandler(SessionRequiredException.class)
    public ResponseEntity<ApiError> noSession() {
        return error(HttpStatus.UNAUTHORIZED, "Please log in first.");
    }

    @ExceptionHandler(UnknownGuestException.class)
    public ResponseEntity<ApiError> unknownGuest() {
        return error(HttpStatus.BAD_REQUEST, "Unknown guest.");
    }

    @ExceptionHandler(ApprovalNotFoundException.class)
    public ResponseEntity<ApiError> approvalNotFound() {
        return error(HttpStatus.NOT_FOUND, "This approval is no longer valid.");
    }

    @ExceptionHandler(InvalidMessageException.class)
    public ResponseEntity<ApiError> invalidMessage(InvalidMessageException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> unreadableBody() {
        return error(HttpStatus.BAD_REQUEST, "Invalid request body.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getAllErrors().stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("Invalid request.");
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler({HandlerMethodValidationException.class, ConstraintViolationException.class})
    public ResponseEntity<ApiError> invalidValidation() {
        return error(HttpStatus.BAD_REQUEST, "Invalid request.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> unexpected(Exception exception) {
        if (exception instanceof ErrorResponse errorResponse) {
            HttpStatusCode status = errorResponse.getStatusCode();
            LOGGER.debug("Handling Spring request error with status {}", status.value());
            return ResponseEntity.status(status).body(new ApiError(springErrorMessage(status)));
        }
        LOGGER.error("Unexpected error handling concierge request", exception);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Please try again.");
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiError(message));
    }

    private static String springErrorMessage(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> "Not found.";
            case 405 -> "Method not allowed.";
            case 415 -> "Please send JSON.";
            default -> status.is4xxClientError()
                    ? "Invalid request."
                    : "Something went wrong. Please try again.";
        };
    }

    public record ApiError(String error) {
    }
}
