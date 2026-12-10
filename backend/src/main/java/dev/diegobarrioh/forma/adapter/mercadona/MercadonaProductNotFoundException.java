package dev.diegobarrioh.forma.adapter.mercadona;

import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;

/**
 * Mercadona explicitly answered that a product no longer exists (HTTP 404 or 410).
 *
 * <p>Extends {@link StoreCatalogUnavailableException} so {@link MercadonaHttpTransport#get} keeps
 * its single exception contract and crawl/category callers remain unaffected, while {@link
 * MercadonaCatalogAdapter#findByExternalId} can tell a discontinued product apart from a network
 * outage or 5xx error and avoid marking healthy products unavailable when the shop is merely down.
 */
public class MercadonaProductNotFoundException extends StoreCatalogUnavailableException {

  public MercadonaProductNotFoundException(String message) {
    super(message);
  }
}
