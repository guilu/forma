package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tests de parseo de formatos de envase de tienda (issue #306). */
class PackageSizeParserTest {

  @ParameterizedTest
  @CsvSource({
    "Botella 1 l, 1, L",
    "Paquete 0.2 kg, 0.2, KG",
    "Pieza 0.45 kg, 0.45, KG",
    "Pieza 0.17 kg, 0.17, KG",
    "Caja 0.8 kg, 0.8, KG",
    "'Bandeja 0,5 kg', 0.5, KG",
    "0.48 kg, 0.48, KG",
    "500 g, 500, G",
    "Paquete 12 ud, 12, UD",
    "12 uds, 12, UD",
    "Botella 750 ml, 0.75, L",
    "Brik 1 L, 1, L"
  })
  void parsesMercadonaAndPlainSinglePackageFormats(
      String raw, String expectedAmount, String expectedUnit) {
    assertThat(PackageSizeParser.parse(raw))
        .isPresent()
        .get()
        .satisfies(
            parsed -> {
              assertThat(parsed.amount()).isEqualByComparingTo(expectedAmount);
              assertThat(parsed.unit()).isEqualTo(expectedUnit);
            });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "   ",
        "Bote",
        "kg",
        "bolsa",
        "pack latas",
        "3 × 80 g",
        "3 x 80 g",
        "Pack-6 1.5 l",
        "Pack 6 1.5 l",
        "0 kg",
        "-1 kg"
      })
  void refusesAmbiguousMultipackOrMissingSizeFormats(String raw) {
    assertThat(PackageSizeParser.parse(raw)).isEmpty();
  }

  @Test
  void refusesNullInput() {
    assertThat(PackageSizeParser.parse(null)).isEmpty();
  }

  @Test
  void normalizesSeparatedAmountAndUnitAndRejectsIncompleteOrZeroPairs() {
    assertThat(PackageSizeParser.fromAmountAndUnit(new BigDecimal("5.0"), "l"))
        .isPresent()
        .get()
        .satisfies(
            parsed -> {
              assertThat(parsed.amount()).isEqualByComparingTo("5");
              assertThat(parsed.unit()).isEqualTo("L");
            });

    assertThat(PackageSizeParser.fromAmountAndUnit(BigDecimal.ZERO, "kg")).isEmpty();
    assertThat(PackageSizeParser.fromAmountAndUnit((BigDecimal) null, "kg")).isEmpty();
    assertThat(PackageSizeParser.fromAmountAndUnit(new BigDecimal("1"), " ")).isEmpty();
  }
}
