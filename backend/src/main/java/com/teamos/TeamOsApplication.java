package com.teamos;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TeamOsApplication {

    public static void main(String[] args) {
        SpringApplication.run(TeamOsApplication.class, args);
    }
}

