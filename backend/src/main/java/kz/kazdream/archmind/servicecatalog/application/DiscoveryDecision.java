package kz.kazdream.archmind.servicecatalog.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;

public enum DiscoveryDecision {
    NEW, NAME_CONFLICT, EXISTING, INACTIVE, DRIFT, FORK, EMPTY, ARCHIVED, MISSING_BRANCH;

    public record Match(String name, String url, String branch, boolean active) {}
    public record Review(DiscoveryDecision decision, List<String> reasons) {}

    public static String defaultName(Entry entry) {
        return entry.fullName().substring(entry.fullName().lastIndexOf('/') + 1);
    }

    /** The caller scopes the catalog match by provider and project ID. */
    public static DiscoveryDecision classify(Entry entry, Optional<ServiceCatalogView> existing) {
        return review(entry, existing.map(s -> new Match(s.name(), s.repositoryUrl(), s.indexedBranch(), s.active())),
                false).decision();
    }

    public static Review review(Entry entry, Optional<Match> existing, boolean nameTaken) {
        var reasons = new ArrayList<String>();
        DiscoveryDecision decision;
        if (existing.isPresent()) {
            Match match = existing.get();
            if (!match.url().equals(entry.repositoryUrl())) reasons.add("URL_CHANGED");
            if (!match.name().equals(defaultName(entry))) reasons.add("NAME_CHANGED");
            if (!match.branch().equals(entry.defaultBranch())) reasons.add("BRANCH_CHANGED");
            decision = !match.active() ? INACTIVE : reasons.isEmpty() ? EXISTING : DRIFT;
        } else if (entry.archived()) {
            decision = ARCHIVED;
        } else if (entry.empty()) {
            decision = EMPTY;
        } else if (entry.fork()) {
            decision = FORK;
        } else if (entry.defaultBranch() == null || entry.defaultBranch().isBlank()) {
            decision = MISSING_BRANCH;
        } else {
            decision = nameTaken ? NAME_CONFLICT : NEW;
        }
        reasons.addFirst(decision.name());
        return new Review(decision, List.copyOf(reasons));
    }
}
