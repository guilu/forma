package dev.diegobarrioh.forma.delivery.nutrition;

import dev.diegobarrioh.forma.application.ResolvedDay;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/**
 * Weekly planned menu read model ({@code GET /api/v1/nutrition/week}): all planned days for the
 * requested calendar week, each with its resolved meals, macros and targets.
 */
public record NutritionWeekResponse(String weekStartDate, Integer weekNumber, List<DayEntry> days) {

  public record DayEntry(int weekNumber, int dayNumber, String date, NutritionDayResponse day) {}

  public static NutritionWeekResponse from(LocalDate referenceDate, List<ResolvedDay> days) {
    LocalDate monday = referenceDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    Integer weekNumber = days.isEmpty() ? null : days.getFirst().weekNumber();
    List<DayEntry> entries =
        days.stream()
            .map(
                resolved -> {
                  LocalDate dayDate =
                      resolved.date() != null
                          ? resolved.date()
                          : monday.plusDays(resolved.dayNumber() - 1L);
                  NutritionDayType type =
                      resolved.dayType() != null ? resolved.dayType() : NutritionDayType.REST;
                  return new DayEntry(
                      resolved.weekNumber(),
                      resolved.dayNumber(),
                      dayDate.toString(),
                      NutritionDayResponse.from(type, resolved));
                })
            .toList();
    return new NutritionWeekResponse(monday.toString(), weekNumber, entries);
  }
}
