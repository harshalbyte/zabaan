package com.zabaan.dto;

import com.zabaan.model.MerchantUser;
import com.zabaan.model.enums.MerchantRole;

import java.util.UUID;

public record UserProfile(
        UUID id,
        String name,
        String phone,
        String businessName,
        MerchantRole role,
        boolean saarthiEnabled,
        String createdAt
) {
    public static UserProfile from(MerchantUser user) {
        return new UserProfile(
                user.getId(),
                user.getName(),
                user.getPhone(),
                user.getBusinessName(),
                user.getRole(),
                user.isSaarthiEnabled(),
                user.getCreatedAt() == null ? null : user.getCreatedAt().toString()
        );
    }
}
