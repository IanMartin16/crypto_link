package com.evilink.crypto_link.controller;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Hidden
@RestController
@RequestMapping("/v1/apikeys")
public class ApiKeyController {

    @PostMapping("/rotate")
    public ResponseEntity<Map<String, Object>> rotate(
            @RequestHeader(
                    name = "X-Api-Key",
                    required = false
            ) String currentKey) {

        return ResponseEntity
                .status(HttpStatus.SERVICE_UNAVAILABLE)
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "ok", false,
                        "error",
                        "Credential rotation temporarily unavailable"
                ));
    }
}