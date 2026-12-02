package com.tenderhaat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TenderHaatApplication {
    public static void main(String[] args) {
        SpringApplication.run(TenderHaatApplication.class, args);
    }
}
