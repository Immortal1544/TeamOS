package com.teamos.common.exception;

import com.teamos.activity.exception.InvalidActivityPaginationException;
import com.teamos.membership.exception.InvalidInvitationRegistrationException;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.notification.exception.InvalidNotificationPaginationException;
import com.teamos.task.exception.TaskVersionConflictException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied() {
        return problem(HttpStatus.FORBIDDEN, "Access denied");
    }

    @ExceptionHandler(TenantResourceNotFoundException.class)
    public ResponseEntity<ProblemDetail> handleTenantResourceNotFound() {
        return problem(HttpStatus.NOT_FOUND, "Resource not found");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleMalformedRequestBody() {
        return problem(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    @ExceptionHandler(InvalidInvitationRegistrationException.class)
    public ResponseEntity<ProblemDetail> handleInvalidInvitationRegistration() {
        return problem(HttpStatus.BAD_REQUEST, "Invitation registration details are invalid");
    }

    @ExceptionHandler(MembershipConflictException.class)
    public ResponseEntity<ProblemDetail> handleMembershipConflict(
            MembershipConflictException exception
    ) {
        return problem(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLockingFailure() {
        return problem(HttpStatus.CONFLICT, "Resource was modified by another request");
    }

    @ExceptionHandler(TaskVersionConflictException.class)
    public ResponseEntity<ProblemDetail> handleTaskVersionConflict(
            TaskVersionConflictException exception
    ) {
        return problem(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(InvalidActivityPaginationException.class)
    public ResponseEntity<ProblemDetail> handleInvalidActivityPagination() {
        return problem(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }

    @ExceptionHandler(InvalidNotificationPaginationException.class)
    public ResponseEntity<ProblemDetail> handleInvalidNotificationPagination() {
        return problem(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidationFailure(
            MethodArgumentNotValidException exception
    ) {
        Map<String, String> errors = new LinkedHashMap<>();
        exception.getBindingResult().getFieldErrors().forEach(error ->
                errors.putIfAbsent(error.getField(), error.getDefaultMessage())
        );

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Request validation failed"
        );
        problem.setProperty("errors", errors);
        return ResponseEntity.badRequest().body(problem);
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        return ResponseEntity.status(status).body(problem);
    }
}
