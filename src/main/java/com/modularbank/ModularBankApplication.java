package com.modularbank;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ModularBankApplication {
    public static void main(String[] args) {
        SpringApplication.run(ModularBankApplication.class, args);
    }
}
