package com.zabaan.controller;

import com.zabaan.dto.AuthResponse;
import com.zabaan.dto.LoginRequest;
import com.zabaan.dto.SaarthiToggleRequest;
import com.zabaan.dto.UserProfile;
import com.zabaan.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/auth/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PatchMapping("/auth/{userId}/saarthi")
    public ResponseEntity<UserProfile> toggleSaarthi(@PathVariable UUID userId,
                                                     @Valid @RequestBody SaarthiToggleRequest request) {
        return ResponseEntity.ok(authService.setSaarthiEnabled(userId, request.enabled()));
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "zabaan-backend");
        return ResponseEntity.ok(body);
    }
}
