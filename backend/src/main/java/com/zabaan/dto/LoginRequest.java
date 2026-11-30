package com.zabaan.dto;

import com.zabaan.model.enums.MerchantRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "phone is required")
        @Pattern(regexp = "^\\+?[0-9\\s\\-()]{7,20}$", message = "phone must be a valid phone number")
        String phone,

        @NotNull(message = "role is required (TRADER, TECHNICIAN or CONTRACTOR)")
        MerchantRole role,

        @Size(max = 120, message = "name must be at most 120 characters")
        String name,

        @Size(max = 160, message = "businessName must be at most 160 characters")
        String businessName
) {
}
