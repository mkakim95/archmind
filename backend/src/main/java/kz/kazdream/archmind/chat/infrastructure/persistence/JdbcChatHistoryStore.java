package kz.kazdream.archmind.chat.infrastructure.persistence;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.ChatRequestException;
import kz.kazdream.archmind.chat.application.ConversationTurn;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore;
import kz.kazdream.archmind.chat.domain.ChatAnswerDetails;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatEvidence;
import kz.kazdream.archmind.chat.domain.ChatHistoryMessage;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;
import kz.kazdream.archmind.chat.domain.ChatSessionSummary;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.servicecatalog.application.port.out.ChatHistoryLifecyclePort;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcChatHistoryStore implements ChatHistoryStore, ChatHistoryLifecyclePort {

    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final SourceLinkPort sourceLinks;

    public JdbcChatHistoryStore(JdbcClient jdbc, SourceLinkPort sourceLinks, ObjectMapper json) {
        this.json = json;
        this.jdbc = jdbc;
        this.sourceLinks = sourceLinks;
    }

    @Override
    public void deleteForService(UUID serviceId) {
        jdbc.sql("""
                        DELETE FROM chat_session session
                        WHERE session.service_id = :serviceId
                           OR EXISTS (
                               SELECT 1
                               FROM chat_session_service scoped_session
                               WHERE scoped_session.session_id = session.id
                                 AND scoped_session.service_id = :serviceId
                           )
                           OR EXISTS (
                               SELECT 1
                               FROM chat_message message
                               JOIN chat_message_service scoped_message
                                 ON scoped_message.message_id = message.id
                               WHERE message.session_id = session.id
                                 AND scoped_message.service_id = :serviceId
                           )
                           OR EXISTS (
                               SELECT 1
                               FROM chat_message message
                               JOIN chat_message_evidence citation
                                 ON citation.message_id = message.id
                               JOIN evidence cited_evidence
                                 ON cited_evidence.id = citation.evidence_id
                               WHERE message.session_id = session.id
                                 AND cited_evidence.service_id = :serviceId
                           )
                        """)
                .param("serviceId", serviceId)
                .update();
    }

    @Override
    @Transactional
    public StartedTurn start(
            UUID requestedSessionId,
            String question,
            Set<UUID> serviceIds,
            Instant at) {
        List<UUID> selected = serviceIds.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        UUID sessionId = requestedSessionId;
        if (sessionId == null) {
            sessionId = UUID.randomUUID();
            jdbc.sql("""
                            INSERT INTO chat_session (
                                id, service_id, title, status, created_at, updated_at
                            ) VALUES (
                                :id, :serviceId, :title, 'ACTIVE', :at, :at
                            )
                            """)
                    .param("id", sessionId)
                    .param("serviceId", selected.getFirst())
                    .param("title", title(question))
                    .param("at", timestamp(at))
                    .update();
        } else {
            String status = jdbc.sql("SELECT status FROM chat_session WHERE id = :id FOR UPDATE")
                    .param("id", sessionId)
                    .query(String.class)
                    .optional()
                    .orElseThrow(() -> notFound(requestedSessionId));
            if (!"ACTIVE".equals(status)) {
                throw new ChatRequestException("CHAT_SESSION_ARCHIVED", "chat session is archived");
            }
        }
        for (UUID serviceId : selected) {
            jdbc.sql("""
                            INSERT INTO chat_session_service (session_id, service_id, created_at)
                            VALUES (:sessionId, :serviceId, :at)
                            ON CONFLICT DO NOTHING
                            """)
                    .param("sessionId", sessionId)
                    .param("serviceId", serviceId)
                    .param("at", timestamp(at))
                    .update();
        }

        List<ConversationTurn> conversation = requestedSessionId == null
                ? List.of() : recentTurns(sessionId, selected);
        UUID messageId = UUID.randomUUID();
        long sequence = nextSequence(sessionId);
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status, created_at
                        ) VALUES (
                            :id, :sessionId, :sequence, 'USER', :content,
                            NULL, 'USER', :at
                        )
                        """)
                .param("id", messageId)
                .param("sessionId", sessionId)
                .param("sequence", sequence)
                .param("content", question)
                .param("at", timestamp(at))
                .update();
        for (UUID serviceId : selected) {
            jdbc.sql("""
                            INSERT INTO chat_message_service (message_id, service_id, created_at)
                            VALUES (:messageId, :serviceId, :at)
                            """)
                    .param("messageId", messageId)
                    .param("serviceId", serviceId)
                    .param("at", timestamp(at))
                    .update();
        }
        touch(sessionId, at);
        return new StartedTurn(sessionId, messageId, conversation);
    }

    // Capture context under the session row lock, before inserting the new question.
    // Only include turns whose entire original scope is still selected.
    private List<ConversationTurn> recentTurns(UUID sessionId, List<UUID> selected) {
        return jdbc.sql("""
                        SELECT left(q.content, 500) AS question, left(a.content, 1000) AS answer
                        FROM chat_message q
                        LEFT JOIN chat_message a ON a.reply_to = q.id AND a.delivery_status = 'ANSWERED'
                        WHERE q.session_id = :sessionId AND q.role = 'USER'
                          AND EXISTS (SELECT 1 FROM chat_message_service s WHERE s.message_id = q.id)
                          AND NOT EXISTS (
                              SELECT 1 FROM chat_message_service s WHERE s.message_id = q.id
                              AND s.service_id NOT IN (:selected))
                        ORDER BY q.sequence_no DESC
                        LIMIT 3
                        """)
                .param("sessionId", sessionId)
                .param("selected", selected)
                .query((rs, row) -> new ConversationTurn(rs.getString("question"), rs.getString("answer")))
                .list().reversed();
    }

    @Override
    public List<ChatSessionSummary> sessions(int offset, int limit) {
        return jdbc.sql("""
                        SELECT id, title, updated_at FROM chat_session
                        ORDER BY updated_at DESC, id LIMIT :limit OFFSET :offset
                        """)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs, row) -> new ChatSessionSummary(rs.getObject("id", UUID.class),
                        rs.getString("title"), rs.getTimestamp("updated_at").toInstant()))
                .list();
    }

    @Override
    @Transactional
    public UUID appendAssistant(
            StartedTurn turn,
            String content,
            ChatResponseMode mode,
            ChatAnswerStatus status,
            ProjectionAvailability projectionAvailability,
            PathAvailability pathAvailability,
            List<Citation> citations,
            ChatAnswerDetails details,
            Instant at) {
        UUID sessionId = turn.sessionId();
        jdbc.sql("SELECT id FROM chat_session WHERE id = :id FOR UPDATE")
                .param("id", sessionId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> notFound(sessionId));
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status, projection_availability,
                            path_availability, created_at, reply_to, answer_details
                        ) VALUES (
                            :id, :sessionId, :sequence, 'ASSISTANT', :content,
                            :mode, :deliveryStatus, :projectionAvailability,
                            :pathAvailability, :at, :replyTo, CAST(:details AS jsonb)
                        )
                        """)
                .param("id", messageId)
                .param("sessionId", sessionId)
                .param("sequence", nextSequence(sessionId))
                .param("content", content)
                .param("replyTo", turn.userMessageId())
                .param("details", json.writeValueAsString(details))
                .param("mode", mode.name())
                .param("deliveryStatus", status.name())
                .param(
                        "projectionAvailability",
                        projectionAvailability == null ? null : projectionAvailability.name(),
                        Types.VARCHAR)
                .param(
                        "pathAvailability",
                        pathAvailability == null ? null : pathAvailability.name(),
                        Types.VARCHAR)
                .param("at", timestamp(at))
                .update();

        Map<UUID, Citation> unique = new LinkedHashMap<>();
        citations.forEach(citation -> unique.putIfAbsent(citation.evidence().evidenceId(), citation));
        int rank = 1;
        for (Citation citation : unique.values()) {
            jdbc.sql("""
                            INSERT INTO chat_message_evidence (
                                message_id, evidence_id, citation_rank, relevance, excerpt, created_at
                            ) VALUES (
                                :messageId, :evidenceId, :rank, :relevance, :excerpt, :at
                            )
                            """)
                    .param("messageId", messageId)
                    .param("evidenceId", citation.evidence().evidenceId())
                    .param("rank", rank++)
                    .param("relevance", boundedScore(citation.relevance()))
                    .param("excerpt", citation.excerpt(), Types.VARCHAR)
                    .param("at", timestamp(at))
                    .update();
        }
        touch(sessionId, at);
        return messageId;
    }

    @Override
    @Transactional(readOnly = true)
    public ChatSessionHistory history(UUID sessionId) {
        SessionRow session = jdbc.sql("""
                        SELECT id, title, status, created_at, updated_at
                        FROM chat_session
                        WHERE id = :id
                        """)
                .param("id", sessionId)
                .query((rs, row) -> new SessionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()))
                .optional()
                .orElseThrow(() -> notFound(sessionId));
        Set<UUID> sessionServices = new LinkedHashSet<>(jdbc.sql("""
                        SELECT service_id
                        FROM chat_session_service
                        WHERE session_id = :sessionId
                        ORDER BY service_id
                        """)
                .param("sessionId", sessionId)
                .query(UUID.class)
                .list());
        List<MessageRow> rows = jdbc.sql("""
                        SELECT id, sequence_no, role, content, response_mode,
                               delivery_status, projection_availability,
                               path_availability, created_at, answer_details
                        FROM chat_message
                        WHERE session_id = :sessionId
                        ORDER BY sequence_no
                        """)
                .param("sessionId", sessionId)
                .query((rs, row) -> new MessageRow(
                        rs.getObject("id", UUID.class),
                        rs.getLong("sequence_no"),
                        rs.getString("role"),
                        rs.getString("content"),
                        rs.getString("response_mode"),
                        rs.getString("delivery_status"),
                        rs.getString("projection_availability"),
                        rs.getString("path_availability"),
                        rs.getString("answer_details"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        List<ChatHistoryMessage> messages = rows.stream()
                .map(row -> new ChatHistoryMessage(
                        row.id(),
                        row.sequence(),
                        row.role(),
                        row.content(),
                        row.mode() == null ? null : ChatResponseMode.valueOf(row.mode()),
                        answerStatus(row.deliveryStatus()),
                        messageServices(row.id()),
                        evidence(row.id()),
                        row.projectionAvailability() == null
                                ? null
                                : ProjectionAvailability.valueOf(row.projectionAvailability()),
                        row.pathAvailability() == null
                                ? null
                                : PathAvailability.valueOf(row.pathAvailability()),
                        row.createdAt(),
                        row.details() == null ? null : json.readValue(row.details(), ChatAnswerDetails.class)))
                .toList();
        return new ChatSessionHistory(
                session.id(), session.title(), session.status(), sessionServices, messages,
                session.createdAt(), session.updatedAt());
    }

    private Set<UUID> messageServices(UUID messageId) {
        return new LinkedHashSet<>(jdbc.sql("""
                        SELECT service_id
                        FROM chat_message_service
                        WHERE message_id = :messageId
                        ORDER BY service_id
                        """)
                .param("messageId", messageId)
                .query(UUID.class)
                .list());
    }

    private List<ChatEvidence> evidence(UUID messageId) {
        return jdbc.sql("""
                        SELECT evidence.id,
                               evidence.repository_id,
                               repository.display_name AS repository_name,
                               repository.provider AS repository_provider,
                               repository.remote_uri AS repository_url,
                               evidence.file_path,
                               evidence.start_line,
                               evidence.end_line,
                               evidence.commit_sha,
                               evidence.analyzer_name,
                               evidence.confidence
                        FROM chat_message_evidence citation
                        JOIN evidence ON evidence.id = citation.evidence_id
                        JOIN source_repository repository ON repository.id = evidence.repository_id
                        WHERE citation.message_id = :messageId
                        ORDER BY citation.citation_rank
                        """)
                .param("messageId", messageId)
                .query((rs, row) -> new ChatEvidence(
                        rs.getObject("id", UUID.class),
                        rs.getObject("repository_id", UUID.class),
                        rs.getString("repository_name"),
                        rs.getString("file_path"),
                        rs.getInt("start_line"),
                        rs.getInt("end_line"),
                        rs.getString("commit_sha"),
                        rs.getString("analyzer_name"),
                        rs.getDouble("confidence"),
                        sourceLinks.create(
                                SourceProvider.valueOf(rs.getString("repository_provider")),
                                rs.getString("repository_url"),
                                rs.getString("commit_sha"),
                                rs.getString("file_path"),
                                rs.getInt("start_line"),
                                rs.getInt("end_line"))))
                .list();
    }

    private long nextSequence(UUID sessionId) {
        return jdbc.sql("""
                        SELECT COALESCE(MAX(sequence_no), -1) + 1
                        FROM chat_message
                        WHERE session_id = :sessionId
                        """)
                .param("sessionId", sessionId)
                .query(Long.class)
                .single();
    }

    private void touch(UUID sessionId, Instant at) {
        jdbc.sql("UPDATE chat_session SET updated_at = :at WHERE id = :id")
                .param("at", timestamp(at))
                .param("id", sessionId)
                .update();
    }

    private static ChatAnswerStatus answerStatus(String deliveryStatus) {
        return switch (deliveryStatus) {
            case "ANSWERED" -> ChatAnswerStatus.ANSWERED;
            case "INSUFFICIENT_DATA" -> ChatAnswerStatus.INSUFFICIENT_DATA;
            default -> null;
        };
    }

    private static String title(String question) {
        return question.length() <= 500 ? question : question.substring(0, 499) + "…";
    }

    private static double boundedScore(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.from(instant);
    }

    private static ChatRequestException notFound(UUID sessionId) {
        return new ChatRequestException(
                "CHAT_SESSION_NOT_FOUND", "chat session was not found: " + sessionId);
    }

    private record SessionRow(
            UUID id, String title, String status, Instant createdAt, Instant updatedAt) {}

    private record MessageRow(
            UUID id,
            long sequence,
            String role,
            String content,
            String mode,
            String deliveryStatus,
            String projectionAvailability,
            String pathAvailability,
            String details,
            Instant createdAt) {}
}
