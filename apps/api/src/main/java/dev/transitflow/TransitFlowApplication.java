package dev.transitflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TransitFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(TransitFlowApplication.class, args);
    }
}
