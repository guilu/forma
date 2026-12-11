package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

class StorePriceFreshnessTest {

  private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

  @Test
  void unpricedItemHasNoFreshnessDataAndIsNotStale() {
    StorePriceFreshness result =
        StorePriceFreshness.evaluate(false, NOW.minus(20, ChronoUnit.DAYS), null, true, NOW, 7);

    assertThat(result).isEqualTo(new StorePriceFreshness(null, null, false));
  }

  @Test
  void priceWithinThresholdIsNotStale() {
    Instant sevenDaysAgo = NOW.minus(7, ChronoUnit.DAYS);

    StorePriceFreshness result =
        StorePriceFreshness.evaluate(true, sevenDaysAgo, null, true, NOW, 7);

    assertThat(result.syncedAt()).isEqualTo(sevenDaysAgo);
    assertThat(result.ageDays()).isEqualTo(7);
    assertThat(result.stale()).isFalse();
  }

  @Test
  void priceBeyondThresholdIsStaleWithAgeInDays() {
    Instant twelveDaysAgo = NOW.minus(12, ChronoUnit.DAYS);

    StorePriceFreshness result =
        StorePriceFreshness.evaluate(true, twelveDaysAgo, null, true, NOW, 7);

    assertThat(result.syncedAt()).isEqualTo(twelveDaysAgo);
    assertThat(result.ageDays()).isEqualTo(12);
    assertThat(result.stale()).isTrue();
  }

  @Test
  void neverSyncedStoreProductIsStaleWithNullAge() {
    StorePriceFreshness result = StorePriceFreshness.evaluate(true, null, null, true, NOW, 7);

    assertThat(result.syncedAt()).isNull();
    assertThat(result.ageDays()).isNull();
    assertThat(result.stale()).isTrue();
  }

  @Test
  void manualProductWithoutTimestampIsNotFlaggedAsUnsynced() {
    StorePriceFreshness result = StorePriceFreshness.evaluate(true, null, null, false, NOW, 7);

    assertThat(result.syncedAt()).isNull();
    assertThat(result.ageDays()).isNull();
    assertThat(result.stale()).isFalse();
  }

  @Test
  void newestBetweenStoreSyncAndManualCheckWins() {
    Instant oldStoreSync = NOW.minus(20, ChronoUnit.DAYS);
    Instant recentManualCheck = NOW.minus(2, ChronoUnit.DAYS);

    StorePriceFreshness result =
        StorePriceFreshness.evaluate(true, oldStoreSync, recentManualCheck, true, NOW, 7);

    assertThat(result.syncedAt()).isEqualTo(recentManualCheck);
    assertThat(result.ageDays()).isEqualTo(2);
    assertThat(result.stale()).isFalse();
  }

  @Test
  void futureTimestampClampsAgeToZero() {
    Instant future = NOW.plus(2, ChronoUnit.HOURS);

    StorePriceFreshness result = StorePriceFreshness.evaluate(true, future, null, true, NOW, 7);

    assertThat(result.ageDays()).isZero();
    assertThat(result.stale()).isFalse();
  }
}
