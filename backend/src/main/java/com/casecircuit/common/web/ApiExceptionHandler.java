package com.casecircuit.common.web;

import java.net.URI;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final String INVALID_VALUE = "Value does not meet the requirements.";

    @ExceptionHandler(ApiFailure.class)
    ResponseEntity<ProblemDetail> businessFailure(ApiFailure failure, HttpServletRequest request) {
        var response = ResponseEntity.status(failure.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (failure.status() == HttpStatus.TOO_MANY_REQUESTS) response.header("Retry-After", "60");
        return response.body(problem(failure.status(), failure.code(), failure.getMessage(), request));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail invalidParameter(HandlerMethodValidationException failure, HttpServletRequest request) {
        if (failure.isForReturnValue()) {
            return unexpectedFailure(failure, request);
        }
        List<Violation> errors = failure.getParameterValidationResults().stream()
                .map(result -> result.getMethodParameter())
                .map(parameter -> {
                    var annotation = parameter.getParameterAnnotation(RequestParam.class);
                    String name = annotation != null && !annotation.name().isBlank()
                            ? annotation.name() : parameter.getParameterName();
                    return new Violation(name != null ? name : "parameter", "INVALID_VALUE", INVALID_VALUE);
                })
                .toList();
        return validationProblem(request, errors);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException failure, HttpServletRequest request) {
        var errors = failure.getBindingResult().getFieldErrors().stream()
                .map(field -> new Violation(field.getField(), "INVALID_VALUE", INVALID_VALUE))
                .toList();
        return validationProblem(request, errors);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ProblemDetail missingParameter(MissingServletRequestParameterException failure, HttpServletRequest request) {
        return validationProblem(request,
                List.of(new Violation(failure.getParameterName(), "REQUIRED", "This parameter is required.")));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail wrongParameterType(MethodArgumentTypeMismatchException failure, HttpServletRequest request) {
        return validationProblem(request, List.of(new Violation(failure.getName(), "INVALID_VALUE", INVALID_VALUE)));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadableBody(HttpServletRequest request) {
        return validationProblem(request, List.of(new Violation("body", "INVALID_JSON", "Expected a valid JSON body.")));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail uploadTooLarge(HttpServletRequest request) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Attachments are limited to 10 MiB.", request);
    }

    @ExceptionHandler({MultipartException.class, MissingServletRequestPartException.class})
    ProblemDetail unreadableUpload(HttpServletRequest request) {
        return validationProblem(request, List.of(new Violation("file", "INVALID_MULTIPART", "Select a valid file.")));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ProblemDetail unsupportedMedia(HttpServletRequest request) {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "MEDIA_TYPE_UNSUPPORTED",
                "The request has an unsupported content type.", request);
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail authenticationRequired(HttpServletRequest request) {
        return problem(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required.", request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ProblemDetail accessDenied(AccessDeniedException failure, HttpServletRequest request) {
        if (failure instanceof CsrfException) {
            return problem(HttpStatus.FORBIDDEN, "CSRF_INVALID", "The CSRF token is missing or invalid.", request);
        }
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access is denied.", request);
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<ProblemDetail> notAcceptable(HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE",
                        "The requested response format is unavailable.", request));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    ProblemDetail notFound(HttpServletRequest request) {
        return problem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource is unavailable.", request);
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    ProblemDetail unavailable(HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "The application is not ready to serve this request.", request);
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail unexpectedFailure(Exception failure, HttpServletRequest request) {
        LOG.error("Unhandled HTTP failure type={}", failure.getClass().getName());
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The request could not be completed.", request);
    }

    private static ProblemDetail validationProblem(HttpServletRequest request, List<Violation> errors) {
        var problem = problem(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Check the request fields.", request);
        problem.setProperty("errors", errors);
        return problem;
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail, HttpServletRequest request) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        problem.setProperty("requestId", RequestIdFilter.getRequestId(request));
        return problem;
    }

    record Violation(String field, String code, String message) {}
}
