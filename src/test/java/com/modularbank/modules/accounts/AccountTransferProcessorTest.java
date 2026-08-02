package com.modularbank.modules.accounts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.modules.accounts.application.AccountTransferProcessor;
import com.modularbank.modules.accounts.domain.Account;
import com.modularbank.modules.accounts.infrastructure.AccountRepository;
import com.modularbank.modules.accounts.infrastructure.ProcessedAccountTransferRepository;
import com.modularbank.shared.infrastructure.MonolithOutboxEvent;
import com.modularbank.shared.infrastructure.MonolithOutboxRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AccountTransferProcessorTest {
    @Test
    void movesBothBalancesAndCreatesResultInOneProcessingStep() throws Exception {
        AccountRepository accounts = mock(AccountRepository.class);
        ProcessedAccountTransferRepository processed = mock(ProcessedAccountTransferRepository.class);
        MonolithOutboxRepository outbox = mock(MonolithOutboxRepository.class);
        AccountTransferProcessor processor = new AccountTransferProcessor(accounts, processed, outbox, new ObjectMapper());
        ReflectionTestUtils.setField(processor, "completedTopic", "account-completed");
        ReflectionTestUtils.setField(processor, "rejectedTopic", "account-rejected");

        UUID transferId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID targetOwner = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        Account source = Account.builder().id(sourceId).userId(owner).accountNumber("A")
            .balance(new BigDecimal("100.0000")).build();
        Account target = Account.builder().id(targetId).userId(targetOwner).accountNumber("B")
            .balance(new BigDecimal("20.0000")).build();
        when(accounts.findAllByIdForUpdate(any())).thenReturn(List.of(source, target));

        String json = """
            {"specversion":"1.0","id":"%s","type":"com.finbank.transfer.requested.v1","data":{
              "transferId":"%s","userId":"%s","sourceAccountId":"%s","targetAccountId":"%s","amount":"25.0000"}}
            """.formatted(UUID.randomUUID(), transferId, owner, sourceId, targetId);

        processor.process(json);

        assertThat(source.getBalance()).isEqualByComparingTo("75.0000");
        assertThat(target.getBalance()).isEqualByComparingTo("45.0000");
        verify(accounts).saveAll(List.of(source, target));
        ArgumentCaptor<MonolithOutboxEvent> event = ArgumentCaptor.forClass(MonolithOutboxEvent.class);
        verify(outbox).save(event.capture());
        assertThat(event.getValue().getTopic()).isEqualTo("account-completed");
        assertThat(event.getValue().getPayload()).contains("account.transfer-completed.v1");
    }
}
