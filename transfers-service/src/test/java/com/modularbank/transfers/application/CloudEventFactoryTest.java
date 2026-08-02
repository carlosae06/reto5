package com.modularbank.transfers.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CloudEventFactoryTest {
    @Test
    void createsVersionedCloudEventWithCorrelation() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        CloudEventFactory factory = new CloudEventFactory(mapper);
        UUID transferId = UUID.randomUUID();
        var event = factory.create("com.finbank.transfer.requested.v1", transferId, null, null,
            Map.of("transferId", transferId.toString()));
        var json = mapper.readTree(event.json());
        assertThat(json.path("specversion").asText()).isEqualTo("1.0");
        assertThat(json.path("correlationid").asText()).isEqualTo(transferId.toString());
        assertThat(json.path("dataschema").asText()).isEqualTo("schemas/transfer-requested-v1.json");
    }
}
