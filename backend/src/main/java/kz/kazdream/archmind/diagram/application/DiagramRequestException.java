package kz.kazdream.archmind.diagram.application;

public class DiagramRequestException extends RuntimeException {

    private final String code;

    public DiagramRequestException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
