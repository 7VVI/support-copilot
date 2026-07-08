package com.hmoob.supportcopilot.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.hmoob.supportcopilot")
public class SupportCopilotApplication {

    public static void main(String[] args) {
        SpringApplication.run(SupportCopilotApplication.class, args);
    }
}
