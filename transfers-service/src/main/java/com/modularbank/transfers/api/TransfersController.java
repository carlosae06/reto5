package com.modularbank.transfers.api;

import com.modularbank.transfers.application.TransferService;
import com.modularbank.transfers.application.dto.TransferRequest;
import com.modularbank.transfers.domain.Transfer;
import com.modularbank.transfers.domain.TransferStatus;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/transfers")
@RequiredArgsConstructor
public class TransfersController {
    private final TransferService transferService;

    @PostMapping
    public ResponseEntity<Transfer> create(
            @RequestBody @Valid TransferRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "traceparent", required = false) String traceParent,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        Transfer created = transferService.create(userId, request, idempotencyKey, traceParent);
        Transfer result = transferService.awaitFinal(created.getId(), userId, Duration.ofSeconds(3));
        if (result.getStatus() == TransferStatus.COMPLETED) {
            return ResponseEntity.status(HttpStatus.CREATED).body(result);
        }
        if (result.getStatus() == TransferStatus.FAILED) {
            return ResponseEntity.unprocessableEntity().body(result);
        }
        return ResponseEntity.accepted()
            .location(java.net.URI.create("/transfers/" + result.getId()))
            .body(result);
    }

    @GetMapping
    public List<Transfer> history(@RequestParam UUID accountId, Authentication authentication) {
        return transferService.history(accountId, (UUID) authentication.getPrincipal());
    }

    @GetMapping("/{id}")
    public Transfer get(@PathVariable UUID id, Authentication authentication) {
        return transferService.get(id, (UUID) authentication.getPrincipal());
    }
}
