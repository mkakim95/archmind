package kz.kazdream.archmind.servicecatalog.application;

import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.RepositoryValidationResult;

public final class CatalogRepositoryValidationException extends RuntimeException {

    private final String code;
    private final boolean retryable;

    public CatalogRepositoryValidationException(RepositoryValidationResult result) {
        super(result.reason());
        this.code = "SOURCE_" + result.status().name();
        this.retryable = result.retryable();
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
