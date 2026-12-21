package com.evilink.crypto_link.controller;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Hidden
@RestController
@RequestMapping("/v1/billing")
public class BillingSupportController {

    public record ResendReq(String email) {}

    @PostMapping("/resend-key")
    public ResponseEntity<Map<String, Object>> resendKey(
            @RequestBody ResendReq req) {

        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "ok", false,
                        "error",
                        "Credential recovery temporarily unavailable"
                ));
    }
}