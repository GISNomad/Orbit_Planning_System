package com.gisnomad.vgs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OrbitPlanningSystemApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrbitPlanningSystemApplication.class, args);
    }
}
