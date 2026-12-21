package com.marianna.gateway.exception;

import com.marianna.gateway.port.DuplicateIdempotencyKeyException;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Maps exceptions to RFC 7807 problem responses.
 *
 * <p>Responses never carry an exception's message: for database and framework errors it can contain SQL, constraint
 * names or payment data. The detail is a fixed text, or the validation messages from the request's constraints. The
 * full exception goes to the log.
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(PaymentNotFoundException.class)
    ProblemDetail handleNotFound(PaymentNotFoundException ex) {
        // A client asking for an unknown id is not a server fault: warn, without a stack trace.
        log.warn("Payment not found: {}", ex.getMessage());
        var p = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Payment not found.");
        p.setTitle("Payment Not Found");
        return p;
    }

    @ExceptionHandler(DuplicateIdempotencyKeyException.class)
    ProblemDetail handleDuplicateIdempotencyKey(DuplicateIdempotencyKeyException ex) {
        log.error("Idempotency key already used, but the existing payment could not be returned", ex);
        var p = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "A payment with this Idempotency-Key already exists. Retry the request.");
        p.setTitle("Idempotency key already exists");
        return p;
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail handleIllegalState(IllegalStateException ex) {
        log.error("Illegal state transition", ex);
        var p = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "The payment is not in a state that allows this operation.");
        p.setTitle("Invalid State Transition");
        return p;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        log.warn("Invalid request", ex);
        var p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request is invalid.");
        p.setTitle("Invalid Request");
        return p;
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ProblemDetail handleOptimisticLockingFailure(OptimisticLockingFailureException ex) {
        log.error("Concurrent modification", ex);
        var p = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "The payment was modified concurrently. Retry the request.");
        p.setTitle("Concurrent modification");
        return p;
    }

    // Also covers DataIntegrityViolationException: request validation should stop bad input before the database, so
    // a violation that still gets here is a server-side bug, not a duplicate request (that is
    // DuplicateIdempotencyKeyException).
    @ExceptionHandler(Exception.class)
    ProblemDetail handleGenericException(Exception ex) {
        log.error("Unhandled exception", ex);
        var p = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");
        p.setTitle("Internal Server Error");
        return p;
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(GlobalExceptionHandler::describe)
                .collect(Collectors.joining(", "));
        return validationFailed(detail);
    }

    // Constraints on handler method parameters, e.g. the Idempotency-Key header.
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String detail = ex.getAllValidationResults().stream()
                .flatMap(GlobalExceptionHandler::describe)
                .collect(Collectors.joining(", "));
        return validationFailed(detail);
    }

    private static ResponseEntity<Object> validationFailed(String detail) {
        var p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        p.setTitle("Validation Failed");
        return ResponseEntity.badRequest().body(p);
    }

    private static String describe(FieldError error) {
        return error.getField() + ": " + error.getDefaultMessage();
    }

    private static Stream<String> describe(ParameterValidationResult result) {
        if (result instanceof ParameterErrors errors) {
            return errors.getFieldErrors().stream().map(GlobalExceptionHandler::describe);
        }
        String name = parameterName(result.getMethodParameter());
        return result.getResolvableErrors().stream()
                .map(MessageSourceResolvable::getDefaultMessage)
                .map(message -> name + ": " + message);
    }

    private static String parameterName(MethodParameter parameter) {
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null) {
            // Not a synthesized annotation, so the name/value alias isn't resolved: @RequestHeader("X") sets value.
            String name = header.name().isEmpty() ? header.value() : header.name();
            if (!name.isEmpty()) {
                return name;
            }
        }
        return parameter.getParameterName();
    }
}
