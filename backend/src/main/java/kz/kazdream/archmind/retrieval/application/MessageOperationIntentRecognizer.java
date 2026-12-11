package kz.kazdream.archmind.retrieval.application;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** A declaration inventory. Named topic, transport, runtime and flow questions keep their usual routes. */
@Component
final class MessageOperationIntentRecognizer implements RetrievalIntentAdapter {
    private static final String RU_SUBJECT = "(?:это |данное )?(?:приложение|сервис)";
    private static final String RU_VERB = "(?:отправляет|посылает|публикует|получает|принимает|потребляет)";
    private static final String RU_ACTION = RU_VERB + "(?:(?: (?:и|или|и/или) |/)" + RU_VERB + ")?";
    private static final String RU_CHANNELS = "(?:по каким каналам|через какие каналы|из каких каналов|в какие каналы)";
    private static final String RU_CONTRACT = "(?:в |по |согласно )(?:контракт[еу] asyncapi|asyncapi(?:[- ]контракт[еу])?)";
    private static final List<Pattern> RUSSIAN = patterns(
            "какие (?:сообщения|события) (?:" + RU_SUBJECT + " " + RU_ACTION + "|" + RU_ACTION + " " + RU_SUBJECT + ")"
                    + "(?:,? (?:и )?" + RU_CHANNELS + ")?(?: " + RU_CONTRACT + ")?",
            RU_CHANNELS + " (?:" + RU_SUBJECT + " " + RU_ACTION + "|" + RU_ACTION + " " + RU_SUBJECT + ") (?:сообщения|события)",
            "какие (?:каналы|сообщения|события)(?: и (?:каналы|сообщения|события))? (?:объявлены |описаны |заданы )?" + RU_CONTRACT);

    private static final String EN_SUBJECT = "(?:does |do )?(?:the |this |our )?(?:application|app|service)";
    private static final String EN_VERB = "(?:send|receive|publish|consume)(?:s|es)?";
    private static final String EN_ACTION = EN_VERB + "(?:(?: (?:and|or|and/or) |/)" + EN_VERB + ")?";
    private static final String EN_CONTRACT = "(?:in|by|according to) (?:the |this )?asyncapi(?: (?:contract|specification|spec))?";
    private static final List<Pattern> ENGLISH = patterns(
            "(?:which|what) (?:messages|events) " + EN_SUBJECT + " " + EN_ACTION
                    + "(?:,? (?:and )?(?:on|over|through|via|from|to) (?:which|what) channels?)?(?: " + EN_CONTRACT + ")?",
            "(?:which|what) channels " + EN_SUBJECT + " " + EN_ACTION + " (?:messages|events)(?: on| to| from| through)?",
            "(?:which|what) (?:channels|messages|events)(?: and (?:channels|messages|events))? (?:are )?"
                    + "(?:declared |defined |described )?" + EN_CONTRACT);

    private static final Pattern SEND = Pattern.compile("send|publish|отправляет|посылает|публикует");
    private static final Pattern RECEIVE = Pattern.compile("receiv|consum|получает|принимает|потребляет");

    @Override
    public Optional<RetrievalIntent> detect(String query) {
        String text = query.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replaceFirst("[?.!]$", "");
        boolean russian = RUSSIAN.stream().anyMatch(pattern -> pattern.matcher(text).matches());
        if (!russian && ENGLISH.stream().noneMatch(pattern -> pattern.matcher(text).matches())) return Optional.empty();
        boolean send = SEND.matcher(text).find();
        boolean receive = RECEIVE.matcher(text).find();
        String direction = "ANY";
        if (send || receive) {
            direction = send && receive ? "BOTH" : send ? "SEND" : "RECEIVE";
        }
        return Optional.of(RetrievalIntent.direct(new StructuredFactIntent(
                StructuredFactIntent.Kind.MESSAGE_OPERATION, direction, russian ? "ru" : "en", text.contains("asyncapi") ? "AsyncAPI" : null)));
    }

    private static List<Pattern> patterns(String... expressions) {
        return Arrays.stream(expressions).map(Pattern::compile).toList();
    }
}
