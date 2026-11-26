package com.miniwriter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MiniWriterApplication {
    public static void main(String[] args) {
        SpringApplication.run(MiniWriterApplication.class, args);
    }
}