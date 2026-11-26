package com.teamos.auth.controller;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.service.AccountRegistrationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class RegistrationController {

    private final AccountRegistrationService accountRegistrationService;

    public RegistrationController(AccountRegistrationService accountRegistrationService) {
        this.accountRegistrationService = accountRegistrationService;
    }

    @PostMapping("/register")
    public ResponseEntity<RegistrationResponse> register(
            @Valid @RequestBody RegistrationRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(accountRegistrationService.register(request));
    }
}
