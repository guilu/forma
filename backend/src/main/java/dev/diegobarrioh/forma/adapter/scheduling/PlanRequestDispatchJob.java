package dev.diegobarrioh.forma.adapter.scheduling;

import dev.diegobarrioh.forma.application.PlanRequestDispatcher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class PlanRequestDispatchJob {

  private final PlanRequestDispatcher dispatcher;
  private final boolean configured;
  private final long deadlineSeconds;

  public PlanRequestDispatchJob(
      PlanRequestDispatcher dispatcher,
      @Value("${forma.plan-agent.base-url:}") String agentUrl,
      @Value("${forma.plan-agent.timeout-seconds:120}") long timeoutSeconds) {
    this.dispatcher = dispatcher;
    this.configured = !agentUrl.isBlank();
    this.deadlineSeconds = timeoutSeconds + 30;
  }

  @Scheduled(fixedDelayString = "${forma.plan-agent.dispatch-delay-ms:5000}")
  public void dispatch() {
    dispatcher.expire(deadlineSeconds);
    if (configured) {
      dispatcher.dispatchNext();
    }
  }
}
