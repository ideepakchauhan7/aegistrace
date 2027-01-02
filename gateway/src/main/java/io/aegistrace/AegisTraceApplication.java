package io.aegistrace;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.modulith.Modulithic;

@SpringBootApplication
@EnableScheduling
@Modulithic
public class AegisTraceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AegisTraceApplication.class, args);
    }
}
