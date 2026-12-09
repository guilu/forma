package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extrae el par {@code (cantidad, unidad)} de textos de formato de envase como los que publica
 * Mercadona («Botella 1 l», «Paquete 0.2 kg», «Pieza 0.45 kg», «Pieza 0.17 kg», «Paquete 12 ud»,
 * «500 g»).
 *
 * <p>Conservador a propósito: solo interpreta envases simples con un único número positivo y una
 * unidad reconocible. Nunca adivina multipacks («3 × 80 g», «Pack-6 1.5 l») ni formatos sin cifra
 * («Bote», «kg», «bolsa»).
 */
public final class PackageSizeParser {

  private static final Pattern SINGLE_PACKAGE =
      Pattern.compile(
          "^(?:\\p{L}+\\s+)?(\\d+(?:[.,]\\d{1,3})?)\\s*(kg|g|l|ml|ud|uds|unidad|unidades)\\.?$",
          Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

  private PackageSizeParser() {}

  /**
   * Cantidad positiva y unidad normalizada en mayúsculas ({@code G}, {@code KG}, {@code L}, {@code
   * UD}).
   */
  public record ParsedPackage(BigDecimal amount, String unit) {}

  /**
   * Intenta extraer {@link ParsedPackage} de un texto libre de formato de envase.
   *
   * @return vacío si el texto está vacío, no lleva cantidad positiva o es un multipack/ambiguo
   */
  public static Optional<ParsedPackage> parse(String text) {
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    Matcher matcher = SINGLE_PACKAGE.matcher(text.trim());
    if (!matcher.matches()) {
      return Optional.empty();
    }
    return fromAmountAndUnit(matcher.group(1), matcher.group(2));
  }

  /**
   * Normaliza un par cantidad + unidad que ya llegó separado (p. ej. {@code unit_size} y {@code
   * size_format} del JSON de Mercadona).
   */
  public static Optional<ParsedPackage> fromAmountAndUnit(String rawAmount, String rawUnit) {
    if (rawAmount == null || rawAmount.isBlank() || rawUnit == null || rawUnit.isBlank()) {
      return Optional.empty();
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(rawAmount.trim().replace(',', '.'));
    } catch (NumberFormatException ex) {
      return Optional.empty();
    }
    return fromAmountAndUnit(amount, rawUnit);
  }

  /** Normaliza un par cantidad numérica + unidad ya separados. */
  public static Optional<ParsedPackage> fromAmountAndUnit(BigDecimal amount, String rawUnit) {
    if (amount == null || amount.signum() <= 0 || rawUnit == null || rawUnit.isBlank()) {
      return Optional.empty();
    }
    String unit = normalizeUnit(rawUnit);
    if ("ML".equals(unit)) {
      BigDecimal liters = amount.movePointLeft(3).stripTrailingZeros();
      if (liters.signum() <= 0 || liters.scale() > 3) {
        return Optional.empty();
      }
      return Optional.of(new ParsedPackage(liters, "L"));
    }
    return Optional.of(new ParsedPackage(amount.stripTrailingZeros(), unit));
  }

  /** Normaliza sinónimos y mayúsculas de unidad de envase ({@code l -> L}, {@code uds -> UD}). */
  public static String normalizeUnit(String rawUnit) {
    if (rawUnit == null || rawUnit.isBlank()) {
      return null;
    }
    String token = rawUnit.trim().toUpperCase(Locale.ROOT);
    return switch (token) {
      case "UDS", "UNIDAD", "UNIDADES" -> "UD";
      default -> token;
    };
  }
}
