package dev.diegobarrioh.forma.adapter.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.diegobarrioh.forma.application.StorePriceRefreshService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * Configuration-gate and delegation tests for {@link StorePriceRefreshJob} (issues #318, #330).
 *
 * <p>Batch pacing, error isolation and concurrency exclusion live in {@link
 * StorePriceRefreshService} and are tested in {@code StorePriceRefreshServiceTest}.
 */
@SpringBootTest
@ActiveProfiles("test")
class StorePriceRefreshJobTest {

  @Autowired private ApplicationContext context;

  @Test
  void jobIsDisabledByDefaultInTestProfile() {
    assertThat(context.getBeansOfType(StorePriceRefreshJob.class)).isEmpty();
  }

  @Test
  void delegatesScheduledRefreshToApplicationService() {
    StorePriceRefreshService refreshService = mock(StorePriceRefreshService.class);
    StorePriceRefreshService.RefreshSummary expected =
        new StorePriceRefreshService.RefreshSummary(3, 2, 1, 0);
    when(refreshService.tryRefreshAll()).thenReturn(Optional.of(expected));

    StorePriceRefreshJob job = new StorePriceRefreshJob(refreshService);

    assertThat(job.refreshAll()).contains(expected);
    verify(refreshService).tryRefreshAll();
  }
}
