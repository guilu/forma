package dev.diegobarrioh.forma.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables lead retention and durable plan request processing. */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
