package com.evilink.crypto_link.controller;

import com.evilink.crypto_link.security.ApiKeyStore;
import com.evilink.crypto_link.security.CredentialLifecycleService;

import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Hidden
@RestController
@RequestMapping("/admin/v1")
public class AdminKeysController {

    private final CredentialLifecycleService lifecycle;

    @Value("${cryptolink.admin.secret:}")
    private String adminSecret;

    @Value("${cryptolink.master.admin.key:}")
    private String masterAdminKey;

    public AdminKeysController(
            CredentialLifecycleService lifecycle) {

        this.lifecycle = lifecycle;
    }

    private boolean matches(
            String expected,
            String provided) {

        if (expected == null || expected.isBlank()
                || provided == null || provided.isBlank()) {
            return false;
        }

        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void requireAdmin(
            String secret,
            String master) {

        boolean validSecret = matches(adminSecret, secret);
        boolean validMaster = matches(masterAdminKey, master);

        if (!validSecret || !validMaster) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Unauthorized"
            );
        }
    }

    // CREATE EXTERNAL CREDENTIAL

    @PostMapping("/credentials")
    public ResponseEntity<Map<String, Object>> create(

            @RequestHeader(
                    value = "x-admin-secret",
                    required = false
            ) String secret,

            @RequestHeader(
                    value = "x-master-admin",
                    required = false
            ) String master,

            @RequestParam(
                    defaultValue = "FREE"
            ) String plan,

            @RequestParam(
                    required = false
            ) String expiresAtIso

    ) {

        requireAdmin(secret, master);

        ApiKeyStore.Plan selectedPlan;

        try {
            selectedPlan = ApiKeyStore.Plan.valueOf(
                    plan.trim().toUpperCase(Locale.ROOT)
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported CryptoLink plan"
            );
        }

        OffsetDateTime expiresAt = null;

        if (expiresAtIso != null
                && !expiresAtIso.isBlank()) {

            try {
                expiresAt = OffsetDateTime.parse(
                        expiresAtIso.trim()
                );
            } catch (DateTimeParseException e) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Invalid expiration date"
                );
            }

            if (!expiresAt.isAfter(OffsetDateTime.now())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Expiration must be in the future"
                );
            }
        }

        CredentialLifecycleService.IssuedCredential issued;

        try {
            issued = lifecycle.createExternal(
                    selectedPlan,
                    expiresAt
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid credential configuration"
            );
        }

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("ok", true);
        response.put("consumerId", issued.consumerId());
        response.put("credentialId", issued.credentialId());
        response.put("consumerType", "EXTERNAL");
        response.put("plan", selectedPlan.name());
        response.put("status", "ACTIVE");
        response.put("apiKey", issued.apiKey());

        response.put(
                "expiresAt",
                issued.expiresAt() == null
                        ? null
                        : issued.expiresAt().toString()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    // REVOKE CREDENTIAL BY ID

    @PostMapping(
        "/consumers/{consumerId}/credentials/{credentialId}/revoke"
    )
    public ResponseEntity<Map<String, Object>> revoke(

            @RequestHeader(
                    value = "x-admin-secret",
                    required = false
            ) String secret,

            @RequestHeader(
                    value = "x-master-admin",
                    required = false
            ) String master,

            @PathVariable("consumerId") UUID consumerId,

            @PathVariable("credentialId") UUID credentialId

    ) {

        requireAdmin(secret, master);

        boolean revoked = lifecycle.revoke(
                consumerId,
                credentialId
        );

        if (!revoked) {
            return ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of(
                            "ok", false,
                            "error",
                            "Credential not found or already revoked"
                    ));
        }

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "ok", true,
                        "consumerId", consumerId,
                        "credentialId", credentialId,
                        "revoked", true
                ));
    }
}