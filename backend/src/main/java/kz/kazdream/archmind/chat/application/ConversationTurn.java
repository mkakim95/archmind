package kz.kazdream.archmind.chat.application;

/** A bounded excerpt used to resolve references, never as repository evidence. */
public record ConversationTurn(String question, String answer) {}
