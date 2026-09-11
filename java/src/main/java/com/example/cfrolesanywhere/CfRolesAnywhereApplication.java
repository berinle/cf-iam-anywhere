package com.example.cfrolesanywhere;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CfRolesAnywhereApplication {

    public static void main(String[] args) {
        SpringApplication.run(CfRolesAnywhereApplication.class, args);
    }
}
