package kz.kazdream.archmind.servicecatalog.application;

import java.util.UUID;

public final class CatalogGroupNotFoundException extends RuntimeException {

    public CatalogGroupNotFoundException(UUID groupId) {
        super("Catalog group " + groupId + " was not found");
    }
}
