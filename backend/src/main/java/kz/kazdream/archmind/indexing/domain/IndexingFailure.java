package kz.kazdream.archmind.indexing.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * How a job failure is recorded: a stable machine-readable summary the catalog and
 * the UI switch on, plus the exception text an operator needs to diagnose the run.
 *
 * <p>Exception messages carry whatever an upstream provider, driver, or analyzer put
 * in them, so the detail is redacted before it leaves this class: URL credentials,
 * secret-looking parameters, authorization headers, and provider access tokens are
 * replaced, the cause chain and stack are capped, and the result is truncated.
 */
public record IndexingFailure(String summary, String detail, boolean deferred) {

    public IndexingFailure(String summary, String detail) {
        this(summary, detail, false);
    }

    /** Admission was deferred before the provider could answer. Refund the claim attempt. */
    public static IndexingFailure deferred(String summary) {
        return new IndexingFailure(summary, null, true);
    }

    private static final int MAX_CAUSES = 5;
    private static final int MAX_FRAMES = 12;
    private static final int MAX_DETAIL_LENGTH = 4_000;
    private static final String APPLICATION_PACKAGE = "kz.kazdream.archmind";
    private static final String REDACTED = "***";

    private static final Pattern URL_CREDENTIALS = Pattern.compile("://[^/@\\s]+@");
    private static final Pattern SECRET_PARAMETER = Pattern.compile(
            "(?i)(private[_-]?token|access[_-]?token|refresh[_-]?token|api[_-]?key|apikey"
                    + "|password|passwd|secret|token)(\\s*[=:]\\s*)[^\\s&,;\"']+");
    private static final Pattern AUTHORIZATION_SCHEME = Pattern.compile(
            "(?i)(\\b(?:bearer|basic)|authorization\\s*[:=]\\s*token)\\s+[\\w.\\-+/=]+");
    private static final Pattern PROVIDER_TOKEN = Pattern.compile(
            "glpat-[\\w-]+|gh[pousr]_[A-Za-z0-9]+|github_pat_[\\w]+");

    public IndexingFailure {
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be blank");
        }
        if (detail != null && detail.isBlank()) {
            detail = null;
        }
    }

    /** A failure that carries no exception. */
    public static IndexingFailure of(String summary) {
        return new IndexingFailure(summary, null);
    }

    /**
     * @param recordDetail when false the exception text is dropped and only the
     *     summary is persisted, restoring the summary-only behavior for deployments
     *     that must keep provider messages out of the database.
     */
    public static IndexingFailure of(String summary, Throwable failure, boolean recordDetail) {
        if (!recordDetail || failure == null) {
            return of(summary);
        }
        return new IndexingFailure(summary, describe(failure));
    }

    private static String describe(Throwable failure) {
        StringBuilder detail = new StringBuilder();
        List<Throwable> chain = chain(failure);
        for (int index = 0; index < chain.size(); index++) {
            Throwable link = chain.get(index);
            detail.append(index == 0 ? "" : "Caused by: ")
                    .append(link.getClass().getSimpleName());
            if (link.getMessage() != null && !link.getMessage().isBlank()) {
                detail.append(": ").append(link.getMessage().strip());
            }
            detail.append('\n');
        }
        for (StackTraceElement frame : frames(chain.getLast())) {
            detail.append("\tat ").append(frame).append('\n');
        }
        return truncate(redact(detail.toString().strip()));
    }

    private static List<Throwable> chain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        Throwable current = failure;
        while (current != null && chain.size() < MAX_CAUSES && !chain.contains(current)) {
            chain.add(current);
            current = current.getCause();
        }
        return chain;
    }

    /** Application frames carry the useful location; anything else is framework noise. */
    private static List<StackTraceElement> frames(Throwable rootCause) {
        List<StackTraceElement> stack = List.of(rootCause.getStackTrace());
        List<StackTraceElement> own = stack.stream()
                .filter(frame -> frame.getClassName().startsWith(APPLICATION_PACKAGE))
                .limit(MAX_FRAMES)
                .toList();
        return own.isEmpty() ? stack.stream().limit(MAX_FRAMES).toList() : own;
    }

    private static String redact(String detail) {
        String redacted = URL_CREDENTIALS.matcher(detail).replaceAll("://" + REDACTED + "@");
        // The scheme runs first so `authorization: Bearer <jwt>` keeps its shape.
        redacted = AUTHORIZATION_SCHEME.matcher(redacted).replaceAll("$1 " + REDACTED);
        redacted = SECRET_PARAMETER.matcher(redacted).replaceAll("$1$2" + REDACTED);
        return PROVIDER_TOKEN.matcher(redacted).replaceAll(REDACTED);
    }

    private static String truncate(String detail) {
        return detail.length() <= MAX_DETAIL_LENGTH
                ? detail
                : detail.substring(0, MAX_DETAIL_LENGTH) + "…";
    }
}
