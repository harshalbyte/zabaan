package com.zabaan.dto;

import jakarta.validation.constraints.NotNull;

public record SaarthiToggleRequest(
        @NotNull(message = "enabled is required (true or false)")
        Boolean enabled
) {
}
