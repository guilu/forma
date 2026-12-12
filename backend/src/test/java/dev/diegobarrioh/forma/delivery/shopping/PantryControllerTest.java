package dev.diegobarrioh.forma.delivery.shopping;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.diegobarrioh.forma.application.NotFoundException;
import dev.diegobarrioh.forma.application.PantryItemView;
import dev.diegobarrioh.forma.application.PantryService;
import dev.diegobarrioh.forma.application.ValidationException;
import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.support.WebMvcAuthTestConfig;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Web-slice tests for {@link PantryController} (issue #307). */
@WebMvcTest(PantryController.class)
@Import(WebMvcAuthTestConfig.class)
class PantryControllerTest {

  @Autowired private MockMvc mockMvc;
  @MockBean private PantryService service;

  @Test
  void listsPantryItemsWithExplicitNullExpiryWhenNonPerishable() throws Exception {
    when(service.listCurrent())
        .thenReturn(
            List.of(
                new PantryItemView(
                    "p1",
                    "whey-protein",
                    "Whey proteína",
                    new BigDecimal("810.0"),
                    LocalDate.of(2026, 7, 6),
                    null,
                    false,
                    false,
                    null,
                    PantryItemSource.AUTO,
                    PantryConsumptionSource.DIARY,
                    null,
                    true)));

    mockMvc
        .perform(get("/api/v1/shopping/pantry"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value("p1"))
        .andExpect(jsonPath("$[0].foodId").value("whey-protein"))
        .andExpect(jsonPath("$[0].foodName").value("Whey proteína"))
        .andExpect(jsonPath("$[0].grams").value(810.0))
        .andExpect(jsonPath("$[0].addedOn").value("2026-07-06"))
        .andExpect(jsonPath("$[0].expiresOn").value(nullValue()))
        .andExpect(jsonPath("$[0].expired").value(false))
        .andExpect(jsonPath("$[0].expiringSoon").value(false))
        .andExpect(jsonPath("$[0].daysUntilExpiry").value(nullValue()))
        .andExpect(jsonPath("$[0].source").value("AUTO"))
        .andExpect(jsonPath("$[0].consumptionSource").value("DIARY"))
        .andExpect(jsonPath("$[0].nonPerishable").value(true))
        .andExpect(content().string(containsString("\"expiresOn\":null")))
        .andExpect(content().string(containsString("\"daysUntilExpiry\":null")))
        .andExpect(content().string(containsString("\"shelfLifeDays\":null")));
  }

  @Test
  void listsExpiringSoonWithDefaultAndCustomWindowAndValidatesRange() throws Exception {
    PantryItemView yogurt =
        new PantryItemView(
            "p3",
            "yogurt",
            "Yogur natural",
            new BigDecimal("300.0"),
            LocalDate.of(2026, 7, 8),
            LocalDate.of(2026, 7, 15),
            false,
            true,
            2,
            PantryItemSource.AUTO,
            7,
            false);
    when(service.listExpiringSoon(3)).thenReturn(List.of(yogurt));
    when(service.listExpiringSoon(5)).thenReturn(List.of(yogurt));
    when(service.listExpiringSoon(-1))
        .thenThrow(new ValidationException("El margen de días debe estar entre 0 y 365."));

    mockMvc
        .perform(get("/api/v1/shopping/pantry/expiring-soon"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].foodId").value("yogurt"))
        .andExpect(jsonPath("$[0].expiresOn").value("2026-07-15"))
        .andExpect(jsonPath("$[0].expiringSoon").value(true))
        .andExpect(jsonPath("$[0].daysUntilExpiry").value(2));

    mockMvc
        .perform(get("/api/v1/shopping/pantry/expiring-soon").param("days", "5"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].foodId").value("yogurt"));

    mockMvc
        .perform(get("/api/v1/shopping/pantry/expiring-soon").param("days", "-1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void upsertsManualPantryItemAndValidatesPositiveGrams() throws Exception {
    when(service.upsertManual(eq("oats"), eq(new BigDecimal("600")), isNull()))
        .thenReturn(
            new PantryItemView(
                "p2",
                "oats",
                "Copos de avena",
                new BigDecimal("600.0"),
                LocalDate.of(2026, 7, 13),
                null,
                false,
                false,
                null,
                PantryItemSource.MANUAL,
                null,
                true));

    mockMvc
        .perform(
            put("/api/v1/shopping/pantry/oats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"grams\":600}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.foodId").value("oats"))
        .andExpect(jsonPath("$.grams").value(600.0))
        .andExpect(jsonPath("$.source").value("MANUAL"))
        .andExpect(jsonPath("$.consumptionSource").value(nullValue()))
        .andExpect(content().string(containsString("\"consumptionSource\":null")));

    mockMvc
        .perform(
            put("/api/v1/shopping/pantry/oats")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"grams\":0}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void deletesPantryItemAndMapsMissingToNotFound() throws Exception {
    mockMvc.perform(delete("/api/v1/shopping/pantry/oats")).andExpect(status().isNoContent());

    doThrow(new NotFoundException("No hay existencias")).when(service).delete("missing");
    mockMvc
        .perform(delete("/api/v1/shopping/pantry/missing"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));
  }
}
