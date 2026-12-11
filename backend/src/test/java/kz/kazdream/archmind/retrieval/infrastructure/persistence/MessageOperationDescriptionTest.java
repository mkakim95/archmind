package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class MessageOperationDescriptionTest {
    @Test
    void rendersLocalIdsWithoutTreatingThemAsAddressesOrDeclaredMessageNames() {
        var fact = new MessageOperationQueries.Operation(UUID.randomUUID(), UUID.randomUUID(), "source-service",
                "api/events.yaml", "onChange", null, "channelSlot", null, "messageSlot", null, false);
        assertThat(fact.describe("en")).contains("Contract api/events.yaml (source-service)", "operation onChange",
                "direction unconfirmed", "message ID messageSlot", "channel ID channelSlot", "message name unconfirmed",
                "channel address unconfirmed").doesNotContain("SEND", "RECEIVE");
        assertThat(fact.describe("ru")).contains("направление не подтверждено", "ID канала channelSlot",
                "адрес канала не подтверждён", "ID сообщения messageSlot", "имя сообщения не подтверждено");
    }
}
