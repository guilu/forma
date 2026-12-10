package dev.diegobarrioh.forma.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables lead retention, durable plan request processing, and weekly store price refresh. */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
