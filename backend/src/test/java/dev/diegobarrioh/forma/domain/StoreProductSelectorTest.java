package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.domain.StoreProductSelector.Candidate;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Regla de elección del producto de tienda más conveniente para cubrir un alimento (#319). */
class StoreProductSelectorTest {

  @Test
  void returnsEmptyForNullOrEmptyCandidates() {
    assertThat(StoreProductSelector.selectBest(null, grams("200"), null)).isEmpty();
    assertThat(StoreProductSelector.selectBest(List.of(), grams("200"), null)).isEmpty();
  }

  /**
   * Criterio #319: con dos productos calculables, gana el que abarata la compra real de lo que pide
   * el plan, incluso si el otro tiene menor precio por kilo o menor id.
   */
  @Test
  void choosesLowerTotalPurchaseCostOverCheaperPerKiloAndLowerId() {
    // 1 kg a 9,00 € (9 €/kg) vs 200 g a 2,30 € (11,50 €/kg).
    Candidate bulk = candidate("mercadona-a-bulk", "1", "KG", "9.00");
    Candidate small = candidate("mercadona-z-small", "200", "G", "2.30");

    // Para 100 g: 1×200 g = 2,30 € gana a 1×1 kg = 9,00 €.
    assertSelectionOrderIndependent(List.of(bulk, small), grams("100"), null, "mercadona-z-small");

    // Para 900 g: 1×1 kg = 9,00 € gana a 5×200 g = 11,50 €.
    assertSelectionOrderIndependent(List.of(bulk, small), grams("900"), null, "mercadona-a-bulk");
  }

  /**
   * Cuando dos productos cuestan exactamente lo mismo en esta compra, desempata el menor precio por
   * unidad comparable (€/kg), dando más producto por el mismo dinero.
   */
  @Test
  void breaksTotalCostTieByLowerPricePerComparableUnit() {
    Candidate smallerBag = candidate("mercadona-a-500g", "500", "G", "2.00");
    Candidate largerBag = candidate("mercadona-z-800g", "0.8", "KG", "2.00");

    // Para 400 g ambos cuestan 2,00 € (1 envase), pero 800 g sale a 2,50 €/kg frente a 4,00 €/kg.
    assertSelectionOrderIndependent(
        List.of(smallerBag, largerBag), grams("400"), null, "mercadona-z-800g");
  }

  /**
   * Criterio #319: un producto sin precio (o con precio no positivo) pierde frente a uno con precio
   * cuando ambos son calculables o ambos no lo son.
   */
  @Test
  void pricedProductBeatsUnpricedProduct() {
    Candidate unpriced = candidate("mercadona-a-noprice", "200", "G", null);
    Candidate zeroPrice = candidate("mercadona-b-zero", "200", "G", "0.00");
    Candidate priced = candidate("mercadona-z-priced", "200", "G", "2.60");

    assertSelectionOrderIndependent(
        List.of(unpriced, zeroPrice, priced), grams("150"), null, "mercadona-z-priced");

    // También cuando ninguno tiene envase calculable.
    Candidate unquantifiedUnpriced = candidate("mercadona-a-raw", null, null, null);
    Candidate unquantifiedPriced = candidate("mercadona-z-raw", null, null, "3.10");
    assertSelectionOrderIndependent(
        List.of(unquantifiedUnpriced, unquantifiedPriced), grams("150"), null, "mercadona-z-raw");
  }

  /** La calculabilidad del envase sigue teniendo prioridad sobre el precio (como antes de #319). */
  @Test
  void coverablePackageWithoutPriceStillBeatsUncoverablePackageWithPrice() {
    Candidate unquantifiedPriced = candidate("mercadona-a-raw", null, null, "1.00");
    Candidate coverableUnpriced = candidate("mercadona-z-kg", "0.5", "KG", null);

    assertSelectionOrderIndependent(
        List.of(unquantifiedPriced, coverableUnpriced), grams("300"), null, "mercadona-z-kg");
  }

  /** Soporta líquidos en litros y unidades con peso por unidad del alimento (#306). */
  @Test
  void comparesLitersAndWeightedUnitPackagesByTotalCostAndUnitPrice() {
    // Huevos (60 g/ud): media docena (360 g) a 1,75 € vs docena (720 g) a 3,05 €.
    BigDecimal eggWeight = grams("60");
    Candidate halfDozen = candidate("mercadona-a-6ud", "6", "UD", "1.75");
    Candidate dozen = candidate("mercadona-z-12ud", "12", "UD", "3.05");

    // 360 g = 6 huevos -> 1×6 ud (1,75 €) gana a 1×12 ud (3,05 €).
    assertSelectionOrderIndependent(
        List.of(halfDozen, dozen), grams("360"), eggWeight, "mercadona-a-6ud");
    // 600 g = 10 huevos -> 1×12 ud (3,05 €) gana a 2×6 ud (3,50 €).
    assertSelectionOrderIndependent(
        List.of(halfDozen, dozen), grams("600"), eggWeight, "mercadona-z-12ud");

    // Sin peso por unidad, UD no es calculable y pierde frente a un envase por peso.
    Candidate byWeight = candidate("mercadona-z-kg", "0.5", "KG", "4.00");
    assertSelectionOrderIndependent(
        List.of(halfDozen, byWeight), grams("360"), null, "mercadona-z-kg");

    // Líquidos en L: 1 L a 0,82 € vs pack 6 L a 4,50 €.
    Candidate oneLiter = candidate("mercadona-a-1l", "1", "L", "0.82");
    Candidate sixLiters = candidate("mercadona-z-6l", "6", "L", "4.50");
    assertSelectionOrderIndependent(
        List.of(oneLiter, sixLiters), grams("500"), null, "mercadona-a-1l");
    assertSelectionOrderIndependent(
        List.of(oneLiter, sixLiters), grams("5500"), null, "mercadona-z-6l");
  }

  /**
   * Sin envase calculable en ninguno de los candidatos, gana el envase provisional más barato; con
   * todo empatado (incluido el precio por kg con distinta unidad G vs KG), el id desempata de forma
   * determinista.
   */
  @Test
  void breaksCompleteTiesDeterministicallyByIdAndPrefersCheaperUncoverable() {
    Candidate expensiveRaw = candidate("mercadona-a-raw", null, null, "4.00");
    Candidate cheapRaw = candidate("mercadona-z-raw", null, null, "2.50");
    assertSelectionOrderIndependent(
        List.of(expensiveRaw, cheapRaw), grams("300"), null, "mercadona-z-raw");

    // Mismo peso expresado en G y KG, mismo precio con distinta escala (2.3 vs 2.30).
    Candidate lowerId = candidate("mercadona-3819", "0.170", "KG", "0.39");
    Candidate higherId = candidate("mercadona-banana", "170", "G", "0.390");
    assertSelectionOrderIndependent(
        List.of(lowerId, higherId), grams("360"), null, "mercadona-3819");
  }

  /**
   * Issue #338: con todo lo demás empatado, gana el producto con origen en tienda ({@code
   * external_id}) aunque el tecleado a mano tenga menor id. Es el que se refresca; el otro no.
   */
  @Test
  void prefersStoreOriginOverHandTypedOnACompleteTie() {
    Candidate handTyped = candidate("mercadona-3819", "0.170", "KG", "0.39");
    Candidate imported = imported("mercadona-banana", "170", "G", "0.390");
    assertSelectionOrderIndependent(
        List.of(handTyped, imported), grams("360"), null, "mercadona-banana");
  }

  /** El origen en tienda solo desempata: no compensa un coste total mayor (#338). */
  @Test
  void storeOriginDoesNotOutweighACheaperPurchase() {
    Candidate cheaperHandTyped = candidate("mercadona-3819", "0.170", "KG", "0.39");
    Candidate pricierImported = imported("mercadona-banana", "0.150", "KG", "0.44");
    assertSelectionOrderIndependent(
        List.of(cheaperHandTyped, pricierImported), grams("150"), null, "mercadona-3819");
  }

  /**
   * Si no se indican gramos positivos (p. ej. consulta sin cantidad), el desempate usa el precio
   * por unidad comparable antes de caer al id.
   */
  @Test
  void usesPricePerComparableUnitWhenNeededGramsIsNotPositive() {
    Candidate priceyPerKg = candidate("mercadona-a", "200", "G", "2.60");
    Candidate cheaperPerKg = candidate("mercadona-z", "0.200", "KG", "2.30");

    assertSelectionOrderIndependent(
        List.of(priceyPerKg, cheaperPerKg), BigDecimal.ZERO, null, "mercadona-z");
  }

  private static void assertSelectionOrderIndependent(
      List<Candidate> candidates, BigDecimal neededGrams, BigDecimal unitWeight, String expected) {
    assertThat(StoreProductSelector.selectBest(candidates, neededGrams, unitWeight))
        .map(Candidate::id)
        .contains(expected);
    assertThat(StoreProductSelector.selectBest(candidates.reversed(), neededGrams, unitWeight))
        .map(Candidate::id)
        .contains(expected);
  }

  private static Candidate candidate(String id, String amount, String unit, String price) {
    return candidate(id, amount, unit, price, false);
  }

  private static Candidate imported(String id, String amount, String unit, String price) {
    return candidate(id, amount, unit, price, true);
  }

  private static Candidate candidate(
      String id, String amount, String unit, String price, boolean fromStore) {
    return new Candidate(
        id,
        amount == null ? null : new BigDecimal(amount),
        unit,
        price == null ? null : new BigDecimal(price),
        fromStore);
  }

  private static BigDecimal grams(String value) {
    return new BigDecimal(value);
  }
}
