package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reads an operation and all its supporting locations together, before applying a fact limit. */
final class MessageOperationQueries {
    private static final String SELECT = """
            WITH snapshots AS (
                SELECT node.id, node.service_id, node.attributes, service.display_name AS service_name,
                       evidence.commit_sha, array_agg(evidence.id) AS evidence_ids,
                       max(evidence.created_at) AS observed_at
                FROM architecture_node node
                JOIN registered_service service ON service.id = node.service_id
                JOIN service_catalog_entry catalog ON catalog.service_id = node.service_id
                JOIN architecture_node_evidence link ON link.node_id = node.id
                    AND link.observed_attributes = node.attributes
                JOIN active_evidence evidence ON evidence.id = link.evidence_id
                    AND evidence.repository_id = catalog.repository_id
                WHERE node.service_id IN (:serviceIds) AND node.node_type = 'MESSAGE_OPERATION'
                    AND service.status = 'ACTIVE' AND catalog.last_indexing_status = 'SUCCEEDED'
                    %s
                GROUP BY node.id, service.display_name, evidence.commit_sha
                HAVING to_jsonb(count(DISTINCT (evidence.file_path, evidence.start_line, evidence.end_line)))
                    = node.attributes -> 'sourceCount'
            ), latest AS (
                SELECT DISTINCT ON (id) * FROM snapshots ORDER BY id, observed_at DESC, commit_sha
            ), facts AS (
                SELECT * FROM latest ORDER BY service_name, attributes ->> 'contractPath',
                    attributes ->> 'operationId', attributes ->> 'messageName', id LIMIT :limit
            )
            SELECT facts.id AS node_id, facts.service_id, facts.service_name,
                   facts.attributes ->> 'contractPath' AS contract_path,
                   facts.attributes ->> 'operationId' AS operation_id,
                   facts.attributes ->> 'direction' AS direction,
                   facts.attributes -> 'reply' = 'true'::jsonb AS is_reply,
                   facts.attributes ->> 'channelId' AS channel_id,
                   facts.attributes ->> 'channelAddress' AS channel_address,
                   facts.attributes ->> 'messageId' AS message_id,
                   facts.attributes ->> 'messageName' AS message_name, %s
            FROM facts JOIN active_evidence evidence ON evidence.id = ANY(facts.evidence_ids)
            JOIN source_repository repository ON repository.id = evidence.repository_id
            ORDER BY facts.service_name, contract_path, operation_id, message_name, facts.id,
                     evidence.file_path, evidence.start_line, evidence.end_line, evidence.id
            """;

    private final JdbcClient jdbc;

    MessageOperationQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<RetrievalCandidate> inventory(StructuredFactIntent intent, Set<UUID> serviceIds, int limit) {
        var query = sql("""
                AND (:direction = 'ANY' OR node.attributes ->> 'direction' = :direction
                     OR (:direction = 'BOTH' AND node.attributes ->> 'direction' IN ('SEND', 'RECEIVE')))
                AND (:format = '' OR node.attributes ->> 'contractFormat' = :format)
                """)
                .param("format", intent.contractFormat() == null ? "" : intent.contractFormat())
                .param("serviceIds", serviceIds).param("direction", intent.identifier()).param("limit", limit);
        return read(query, intent.language(), 1);
    }

    List<RetrievalCandidate> matchingNodes(List<UUID> ids, Set<UUID> serviceIds, double score) {
        if (ids.isEmpty()) return List.of();
        var query = sql("AND node.id IN (:ids)")
                .param("serviceIds", serviceIds).param("ids", ids).param("limit", ids.size());
        return read(query, "en", score);
    }

    private JdbcClient.StatementSpec sql(String predicate) {
        return jdbc.sql(SELECT.formatted(predicate, RetrievalEvidenceLoader.EVIDENCE_COLUMNS));
    }

    private static List<RetrievalCandidate> read(JdbcClient.StatementSpec query, String language, double score) {
        var groups = new LinkedHashMap<Operation, List<RetrievalEvidence>>();
        query.query(rs -> {
            var operation = new Operation(rs.getObject("node_id", UUID.class), rs.getObject("service_id", UUID.class),
                    rs.getString("service_name"), rs.getString("contract_path"), rs.getString("operation_id"),
                    rs.getString("direction"), rs.getString("channel_id"), rs.getString("channel_address"),
                    rs.getString("message_id"), rs.getString("message_name"), rs.getBoolean("is_reply"));
            groups.computeIfAbsent(operation, ignored -> new ArrayList<>())
                    .add(RetrievalEvidenceLoader.EVIDENCE_MAPPER.mapRow(rs, 0));
        });
        return groups.entrySet().stream().map(entry -> {
            Operation fact = entry.getKey();
            return new RetrievalCandidate("node:" + fact.id(), fact.serviceId(), RetrievalResultType.STRUCTURED_FACT,
                    score, fact.service() + " · " + fact.contract(), fact.describe(language), entry.getValue(), null, true);
        }).toList();
    }

    record Operation(UUID id, UUID serviceId, String service, String contract, String operation, String direction,
                     String channelId, String address, String messageId, String message, boolean reply) {
        String describe(String language) {
            boolean ru = "ru".equals(language);
            String action = switch (direction) {
                case "SEND" -> ru ? "отправка (SEND)" : "send (SEND)";
                case "RECEIVE" -> ru ? "получение (RECEIVE)" : "receive (RECEIVE)";
                case null, default -> ru ? "направление не подтверждено" : "direction unconfirmed";
            };
            var fields = new ArrayList<String>();
            fields.add((ru ? "По контракту " : "Contract ") + contract + " (" + service + ") — " + action);
            if (operation != null) {
                String role = reply ? (ru ? "ответ на операцию " : "reply to operation ")
                        : (ru ? "операция " : "operation ");
                fields.add(role + operation);
            }
            if (messageId != null) fields.add((ru ? "ID сообщения " : "message ID ") + messageId);
            fields.add(message == null ? (ru ? "имя сообщения не подтверждено" : "message name unconfirmed")
                    : (ru ? "сообщение " : "message ") + message);
            if (channelId != null) fields.add((ru ? "ID канала " : "channel ID ") + channelId);
            fields.add(address == null ? (ru ? "адрес канала не подтверждён" : "channel address unconfirmed")
                    : (ru ? "адрес канала " : "channel address ") + address);
            return String.join(", ", fields);
        }
    }
}
