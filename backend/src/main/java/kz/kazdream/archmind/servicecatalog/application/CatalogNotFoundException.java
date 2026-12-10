package kz.kazdream.archmind.servicecatalog.application;

import java.util.UUID;

public final class CatalogNotFoundException extends RuntimeException {

    public CatalogNotFoundException(UUID serviceId) {
        super("Catalog service " + serviceId + " was not found");
    }
}
