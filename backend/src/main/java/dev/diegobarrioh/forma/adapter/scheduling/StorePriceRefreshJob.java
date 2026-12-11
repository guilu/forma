package dev.diegobarrioh.forma.adapter.scheduling;

import dev.diegobarrioh.forma.application.StorePriceRefreshService;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically triggers the store price batch refresh (issue #318, #330).
 *
 * <p>Thin driving adapter mirroring {@link PlanLeadRetentionJob}: the cron trigger lives here as
 * infrastructure, while batch orchestration, pacing and concurrency exclusion live in {@link
 * StorePriceRefreshService} so the admin endpoint shares the exact same flow without depending on
 * scheduling. Can be disabled via {@code forma.store-prices.refresh.enabled=false} (disabled in
 * {@code application-test.yml}).
 */
@Component
@ConditionalOnProperty(
    name = "forma.store-prices.refresh.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class StorePriceRefreshJob {

  private final StorePriceRefreshService refreshService;

  public StorePriceRefreshJob(StorePriceRefreshService refreshService) {
    this.refreshService = refreshService;
  }

  /**
   * Runs weekly at 04:15 UTC on Sundays by default (quiet hour, matching Mercadona's weekly price
   * cadence).
   */
  @Scheduled(cron = "${forma.store-prices.refresh.cron:0 15 4 * * SUN}", zone = "UTC")
  public void runScheduledRefresh() {
    refreshAll();
  }

  /** Delegates to the application batch refresh; returns empty if another run is already active. */
  public Optional<StorePriceRefreshService.RefreshSummary> refreshAll() {
    return refreshService.tryRefreshAll();
  }
}
