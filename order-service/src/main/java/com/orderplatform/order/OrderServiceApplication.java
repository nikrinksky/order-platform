package com.orderplatform.order;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Order service entry point.
 *
 * <p>Scheduling is on because two background passes are part of the order lifecycle: the deferred
 * stock releases and, in a demo, the fulfilment simulator.
 */
@EnableScheduling
@SpringBootApplication
public class OrderServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
