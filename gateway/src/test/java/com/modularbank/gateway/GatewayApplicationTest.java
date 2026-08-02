package com.modularbank.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
    "spring.cloud.gateway.enabled=false",
    "management.tracing.enabled=false"
})
class GatewayApplicationTest {
    @Test
    void contextLoads() {
    }
}
