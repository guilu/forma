package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Pure domain tests for {@link PantryItem} expiry and expiring-soon rules (issues #307, #326). */
class PantryItemTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 7, 13);

  @Test
  void flagsItemsExpiringWithinWindowAndExcludesExpiredOrFurtherOut() {
    PantryItem expired = item(LocalDate.of(2026, 7, 10), LocalDate.of(2026, 7, 12));
    PantryItem expiresToday = item(LocalDate.of(2026, 7, 10), TODAY);
    PantryItem expiresTomorrow = item(LocalDate.of(2026, 7, 10), TODAY.plusDays(1));
    PantryItem expiresInTwoDays = item(LocalDate.of(2026, 7, 10), TODAY.plusDays(2));
    PantryItem expiresInThreeDays = item(LocalDate.of(2026, 7, 10), TODAY.plusDays(3));
    PantryItem expiresInFourDays = item(LocalDate.of(2026, 7, 10), TODAY.plusDays(4));

    assertThat(expired.isExpiredOn(TODAY)).isTrue();
    assertThat(expired.isExpiringSoonOn(TODAY, 3)).isFalse();
    assertThat(expired.daysUntilExpiryOn(TODAY)).hasValue(-1);

    assertThat(expiresToday.isExpiredOn(TODAY)).isFalse();
    assertThat(expiresToday.isExpiringSoonOn(TODAY, 3)).isTrue();
    assertThat(expiresToday.isExpiringSoonOn(TODAY, 0)).isTrue();
    assertThat(expiresToday.daysUntilExpiryOn(TODAY)).hasValue(0);

    assertThat(expiresTomorrow.isExpiringSoonOn(TODAY, 3)).isTrue();
    assertThat(expiresTomorrow.daysUntilExpiryOn(TODAY)).hasValue(1);

    assertThat(expiresInTwoDays.isExpiringSoonOn(TODAY, 3)).isTrue();
    assertThat(expiresInTwoDays.daysUntilExpiryOn(TODAY)).hasValue(2);

    assertThat(expiresInThreeDays.isExpiringSoonOn(TODAY, 3)).isTrue();
    assertThat(expiresInThreeDays.daysUntilExpiryOn(TODAY)).hasValue(3);

    assertThat(expiresInFourDays.isExpiringSoonOn(TODAY, 3)).isFalse();
    assertThat(expiresInFourDays.isExpiringSoonOn(TODAY, 4)).isTrue();
    assertThat(expiresInFourDays.daysUntilExpiryOn(TODAY)).hasValue(4);
  }

  @Test
  void itemWithoutExpiryNeverExpiresOrExpiresSoon() {
    PantryItem nonPerishable = item(LocalDate.of(2026, 7, 1), null);

    assertThat(nonPerishable.isExpiredOn(TODAY)).isFalse();
    assertThat(nonPerishable.isExpiringSoonOn(TODAY, 3)).isFalse();
    assertThat(nonPerishable.isExpiringSoonOn(TODAY, 365)).isFalse();
    assertThat(nonPerishable.daysUntilExpiryOn(TODAY)).isEmpty();
  }

  @Test
  void rejectsNegativeWindow() {
    PantryItem yogur = item(TODAY, TODAY.plusDays(2));
    assertThatThrownBy(() -> yogur.isExpiringSoonOn(TODAY, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void allowsConsumptionSourceOnlyForAutoItems() {
    PantryItem autoFromDiary =
        new PantryItem(
            "rice",
            new BigDecimal("400"),
            TODAY,
            null,
            PantryItemSource.AUTO,
            PantryConsumptionSource.DIARY);
    assertThat(autoFromDiary.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);

    assertThatThrownBy(
            () ->
                new PantryItem(
                    "rice",
                    new BigDecimal("400"),
                    TODAY,
                    null,
                    PantryItemSource.MANUAL,
                    PantryConsumptionSource.DIARY))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static PantryItem item(LocalDate addedOn, LocalDate expiresOn) {
    return new PantryItem(
        "yogurt", new BigDecimal("300"), addedOn, expiresOn, PantryItemSource.AUTO);
  }
}
