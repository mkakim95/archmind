package kz.kazdream.archmind.chat.application;

public final class ChatRequestException extends RuntimeException {

    private final String code;

    public ChatRequestException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
