package com.teamos.auth.controller;

import com.teamos.auth.exception.PasswordChangeException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AuthController.class)
public class PasswordChangeExceptionHandler {

    @ExceptionHandler(PasswordChangeException.class)
    public ResponseEntity<ProblemDetail> handlePasswordChangeFailure(PasswordChangeException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                exception.getStatus(),
                exception.getMessage()
        );
        return ResponseEntity.status(exception.getStatus()).body(problem);
    }
}
