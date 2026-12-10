package kz.kazdream.archmind.source.domain;

import java.util.Locale;

/**
 * Repository hosting providers ArchMind can read source material from. The core
 * knowledge model stays provider neutral; each value selects an adapter.
 */
public enum SourceProvider {
    GITLAB("GitLab"),
    GITHUB("GitHub"),
    GITEA("Gitea");

    private final String displayName;

    SourceProvider(String displayName) {
        this.displayName = displayName;
    }

    public static SourceProvider of(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("provider must not be blank");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT).replaceAll("[-\\s]+", "_");
        for (SourceProvider provider : values()) {
            if (provider.name().equals(normalized)) {
                return provider;
            }
        }
        throw new IllegalArgumentException("provider is not supported: " + value);
    }

    public String identifier() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String displayName() {
        return displayName;
    }
}
