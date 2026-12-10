package kz.kazdream.archmind.servicecatalog.application;

public final class CatalogConflictException extends RuntimeException {

    private final String code;

    public CatalogConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public static CatalogConflictException sourceChangeRequiresDeactivation() {
        return new CatalogConflictException(
                "SOURCE_CHANGE_REQUIRES_DEACTIVATION",
                "Deactivate the service before changing its repository, provider project, or indexed branch");
    }

    public String code() {
        return code;
    }
}
