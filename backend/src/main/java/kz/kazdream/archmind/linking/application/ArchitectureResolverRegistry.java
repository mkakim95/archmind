package kz.kazdream.archmind.linking.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.StableHash;

public final class ArchitectureResolverRegistry {

    private final List<ArchitectureLinkResolver> resolvers;
    private final String version;
    private final RequiredLinkingFacts requiredFacts;

    public ArchitectureResolverRegistry(List<ArchitectureLinkResolver> resolvers) {
        this.resolvers = resolvers.stream()
                .sorted((left, right) -> left.name().compareTo(right.name()))
                .toList();
        validateIdentities(this.resolvers);
        // A storage format change requires republishing from existing indexed facts.
        this.version = StableHash.sha256("fact-support-v1|" + this.resolvers.stream()
                .map(resolver -> resolver.name() + ":" + resolver.version())
                .reduce((left, right) -> left + "|" + right)
                .orElse(""));
        this.requiredFacts = this.resolvers.stream()
                .map(ArchitectureLinkResolver::requiredFacts)
                .reduce(RequiredLinkingFacts.none(), RequiredLinkingFacts::merge);
    }

    public List<ArchitectureLinkResolver> resolvers() {
        return resolvers;
    }

    public String version() {
        return version;
    }

    /** Union of every registered resolver's declaration, at the widest scope requested. */
    public RequiredLinkingFacts requiredFacts() {
        return requiredFacts;
    }

    private static void validateIdentities(List<ArchitectureLinkResolver> resolvers) {
        Set<String> names = new HashSet<>();
        for (ArchitectureLinkResolver resolver : resolvers) {
            if (resolver.name() == null || resolver.name().isBlank()
                    || resolver.version() == null || resolver.version().isBlank()) {
                throw new IllegalStateException("architecture resolver identity must not be blank");
            }
            if (resolver.requiredFacts() == null) {
                throw new IllegalStateException(
                        "architecture resolver must declare required facts: " + resolver.name());
            }
            if (!names.add(resolver.name())) {
                throw new IllegalStateException("duplicate architecture resolver: " + resolver.name());
            }
        }
    }
}
