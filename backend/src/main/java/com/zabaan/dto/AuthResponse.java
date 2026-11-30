package com.zabaan.dto;

public record AuthResponse(
        boolean newUser,
        UserProfile user,
        WorkspaceConfig workspace
) {
}
