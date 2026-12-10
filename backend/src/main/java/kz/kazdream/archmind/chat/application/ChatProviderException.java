package kz.kazdream.archmind.chat.application;

public final class ChatProviderException extends RuntimeException {

    public ChatProviderException(String message) {
        super(message);
    }

    public ChatProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
