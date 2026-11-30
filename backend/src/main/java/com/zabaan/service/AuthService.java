package com.zabaan.service;

import com.zabaan.dto.AuthResponse;
import com.zabaan.dto.LoginRequest;
import com.zabaan.dto.UserProfile;
import com.zabaan.exception.BadRequestException;
import com.zabaan.exception.NotFoundException;
import com.zabaan.model.MerchantUser;
import com.zabaan.repository.MerchantUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final MerchantUserRepository repository;
    private final WorkspaceConfigService workspaceConfigService;

    /**
     * Finds a user by phone or creates one. Intentionally not wrapped in a single
     * transaction: if two concurrent first-time logins race on the unique phone
     * constraint, the loser can safely re-read the winner's row.
     */
    public AuthResponse login(LoginRequest request) {
        String phone = normalizePhone(request.phone());

        Optional<MerchantUser> existing = repository.findByPhone(phone);
        boolean created = false;
        MerchantUser user;

        if (existing.isPresent()) {
            user = applyLogin(existing.get(), request);
        } else {
            try {
                user = repository.saveAndFlush(MerchantUser.builder()
                        .phone(phone)
                        .role(request.role())
                        .name(clean(request.name()))
                        .businessName(clean(request.businessName()))
                        .build());
                created = true;
            } catch (DataIntegrityViolationException race) {
                MerchantUser winner = repository.findByPhone(phone).orElseThrow(() -> race);
                user = applyLogin(winner, request);
            }
        }

        return new AuthResponse(created, UserProfile.from(user), workspaceConfigService.forRole(user.getRole()));
    }

    public UserProfile setSaarthiEnabled(UUID userId, boolean enabled) {
        MerchantUser user = repository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found: " + userId));
        user.setSaarthiEnabled(enabled);
        return UserProfile.from(repository.save(user));
    }

    private MerchantUser applyLogin(MerchantUser user, LoginRequest request) {
        boolean changed = false;

        if (user.getRole() != request.role()) {
            user.setRole(request.role());
            changed = true;
        }
        String name = clean(request.name());
        if (name != null && !name.equals(user.getName())) {
            user.setName(name);
            changed = true;
        }
        String businessName = clean(request.businessName());
        if (businessName != null && !businessName.equals(user.getBusinessName())) {
            user.setBusinessName(businessName);
            changed = true;
        }
        return changed ? repository.save(user) : user;
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Strips spaces, dashes and brackets; keeps a leading '+'. Requires 7-15 digits. */
    static String normalizePhone(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        boolean plus = trimmed.startsWith("+");
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (digits.length() < 7 || digits.length() > 15) {
            throw new BadRequestException("phone must contain between 7 and 15 digits");
        }
        return plus ? "+" + digits : digits;
    }
}
