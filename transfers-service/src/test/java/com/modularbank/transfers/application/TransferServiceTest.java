package com.modularbank.transfers.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.transfers.application.dto.TransferRequest;
import com.modularbank.transfers.infrastructure.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class TransferServiceTest {
    @Test
    void rejectsSelfTransferBeforePersisting() {
        TransferService service = new TransferService(
            mock(TransferRepository.class), mock(IdempotencyRepository.class),
            mock(InboxEventRepository.class), mock(OutboxEventRepository.class),
            new CloudEventFactory(new ObjectMapper()), new ObjectMapper());
        UUID accountId = UUID.randomUUID();
        var request = new TransferRequest(accountId, accountId, new BigDecimal("10.00"), null);

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), request, "key", null))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("different");
    }
}
