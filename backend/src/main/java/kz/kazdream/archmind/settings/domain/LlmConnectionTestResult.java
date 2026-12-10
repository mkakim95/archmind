package kz.kazdream.archmind.settings.domain;

public record LlmConnectionTestResult(boolean ok, long latencyMillis, String message) {}

