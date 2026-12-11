package kz.kazdream.archmind.analysis.asyncapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Fact;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Location;
import org.junit.jupiter.api.Test;

class AsyncApiParserTest {
    private final AsyncApiParser parser = new AsyncApiParser();

    @Test
    void v26ResolvesOneOfAcrossFilesAndUsesTheApplicationPerspective() {
        parser.add("spec/contract.yaml", """
                asyncapi: 2.6.0
                channels:
                  resource.changed:
                    publish:
                      operationId: handle
                      message:
                        oneOf:
                          - $ref: '../messages/list.json#/definitions/0'
                          - name: Inline
                    subscribe:
                      message: {name: Outgoing}
                """);
        parser.add("messages/list.json", """
                {"definitions": [
                  {"$ref": "names.yml#/escaped~1name~0"},
                  {"name":"Unused"}
                ]}
                """);
        parser.add("messages/names.yml", """
                escaped/name~:
                  name: Changed
                """);
        assertThat(parser.facts()).extracting(Fact::operationId, Fact::direction, Fact::channelAddress, Fact::messageName)
                .containsExactlyInAnyOrder(tuple("handle", "RECEIVE", "resource.changed", "Changed"),
                        tuple("handle", "RECEIVE", "resource.changed", "Inline"),
                        tuple(null, "SEND", "resource.changed", "Outgoing"));
        var changed = parser.facts().stream().filter(fact -> "Changed".equals(fact.messageName())).findFirst().orElseThrow();
        assertThat(changed.locations()).contains(new Location("spec/contract.yaml", 4, 4),
                new Location("spec/contract.yaml", 8, 8), new Location("messages/list.json", 2, 2),
                new Location("messages/names.yml", 2, 2));
    }

    @Test
    void v3ResolvesReferencedOperationsAndChannelsAndRestrictsTheirMessagesByChannelSlot() {
        parser.add("contract.json", """
                {
                  "asyncapi": "3.1.0",
                  "channels": {"resources": {"$ref":"parts/ch.yml"}},
                  "operations": {
                    "emit": {"$ref":"parts/ops.yml#/emit"},
                    "listen": {"action":"receive", "channel":{"$ref":"#/channels/resources"}}
                  }
                }
                """);
        parser.add("parts/ops.yml", """
                emit:
                  action: send
                  channel: {$ref: '../contract.json#/channels/resources'}
                  messages:
                    - {$ref: './ch.yml#/messages/edited'}
                    - {$ref: './defs.yml#/outOfChannel'}
                """);
        parser.add("parts/ch.yml", """
                address: resource.stream
                messages:
                  edited: {$ref: './defs.yml#/change'}
                  created: {name: Created}
                """);
        parser.add("parts/defs.yml", """
                change: {name: Changed}
                outOfChannel: {name: Outside}
                """);
        assertThat(parser.facts()).extracting(Fact::operationId, Fact::direction, Fact::channelId,
                        Fact::channelAddress, Fact::messageName)
                .containsExactlyInAnyOrder(tuple("emit", "SEND", "resources", "resource.stream", "Changed"),
                        tuple("listen", "RECEIVE", "resources", "resource.stream", "Changed"),
                        tuple("listen", "RECEIVE", "resources", "resource.stream", "Created"));
        var sent = parser.facts().stream().filter(fact -> "SEND".equals(fact.direction())).findFirst().orElseThrow();
        assertThat(sent.locations()).contains(new Location("contract.json", 5, 5), new Location("parts/ops.yml", 2, 2),
                new Location("parts/ops.yml", 3, 3), new Location("parts/ops.yml", 5, 5),
                new Location("contract.json", 3, 3), new Location("parts/ch.yml", 1, 1),
                new Location("parts/ch.yml", 3, 3), new Location("parts/defs.yml", 1, 1));
    }

    @Test
    void operationSelectionCanTraverseAReferencedChannelToItsMessageSlot() {
        parser.add("contract.yaml", """
                asyncapi: 3.0.0
                channels:
                  data: {$ref: './topics.yml#/definitions/resource'}
                operations:
                  sendUpdate:
                    action: send
                    channel: {$ref: '#/channels/data'}
                    messages:
                      - {$ref: '#/channels/data/messages/changed'}
                """);
        parser.add("topics.yml", """
                definitions:
                  resource:
                    address: resources
                    messages:
                      changed: {name: Update}
                      added: {name: Created}
                """);
        assertThat(parser.facts()).filteredOn(fact -> "SEND".equals(fact.direction()))
                .extracting(Fact::messageName).containsExactly("Update");
        assertThat(parser.facts()).filteredOn(fact -> fact.direction() == null)
                .extracting(Fact::messageName).containsExactly("Created");
    }

    @Test
    void resolvesChannelReferenceChainsAndRejectsSelectionsFromASiblingChannelSharingItsDefinition() {
        parser.add("contract.yml", """
                asyncapi: 3.0.0
                channels:
                  first: {$ref: './shared.yml'}
                  second: {$ref: './shared.yml'}
                operations:
                  consume:
                    action: receive
                    channel: {$ref: 'links.yml#/selected'}
                    messages:
                      - {$ref: '#/channels/second/messages/other'}
                      - {$ref: '#/channels/first/messages/allowed'}
                """);
        parser.add("links.yml", "selected: {$ref: 'contract.yml#/channels/first'}");
        parser.add("shared.yml", """
                address: stream
                messages:
                  allowed: {name: Changed}
                  other: {name: Unselected}
                """);
        assertThat(parser.facts()).filteredOn(fact -> "consume".equals(fact.operationId()))
                .extracting(Fact::channelId, Fact::messageId, Fact::messageName)
                .containsExactly(tuple("first", "allowed", "Changed"));
    }

    @Test
    void boundsOperationMessageExpansionPerContractAndPreservesOtherRoots() {
        var wide = new StringBuilder("asyncapi: 3.0.0\nchannels:\n  data:\n    messages:\n");
        for (int i = 0; i < 250; i++) {
            wide.append("      m").append(i).append(": {}\n");
        }
        wide.append("operations:\n");
        for (int i = 0; i < 250; i++) {
            wide.append("  op").append(i).append(": {action: send, channel: {$ref: '#/channels/data'}}\n");
        }
        parser.add("expanded.yml", wide.toString());
        parser.add("small.yml", "asyncapi: 2.6.0\nchannels: {local: {subscribe: {}}}");
        assertThat(parser.contractPaths()).containsExactlyInAnyOrder("expanded.yml", "small.yml");
        assertThat(parser.facts()).hasSize(1);
        assertThat(parser.facts().getFirst().contractPath()).isEqualTo("small.yml");
    }

    @Test
    void rejectsNonJsonSyntaxInJsonFilesAndOversizedOrAliasedYaml() {
        parser.add("wrong.json", "{asyncapi: 2.6.0, channels: {fake: {subscribe: {}}}}");
        parser.add("alias.yml", "asyncapi: 2.6.0\nchannels: {a: &topic {publish: {}}, b: *topic}");
        parser.add("huge.yaml", "asyncapi: 2.6.0\nchannels: {fake: {publish: {}}}\n# " + "a".repeat(1_048_576));
        assertThat(parser.facts()).isEmpty();
    }

    @Test
    void keepsChannelSlotIdsDistinctFromOptionalNamesAndV2ExplicitMessageIds() {
        parser.add("v3.json", """
                {"asyncapi":"3.0.0","channels":{"topic":{"messages":{
                  "first":{"name":"SharedName"}, "second":{"name":"SharedName"}, "third":{}
                }}}}
                """);
        parser.add("v2.yml", """
                asyncapi: 2.6.0
                channels:
                  resources:
                    subscribe: {message: {messageId: event.key, name: Changed}}
                """);
        assertThat(parser.facts()).extracting(Fact::contractPath, Fact::messageId, Fact::messageName)
                .containsExactlyInAnyOrder(tuple("v3.json", "first", "SharedName"), tuple("v3.json", "second", "SharedName"),
                        tuple("v3.json", "third", null), tuple("v2.yml", "event.key", "Changed"));
    }

    @Test
    void yaml12StringsMatchJsonWithoutConvertingNumbersBooleansOrExplicitTagsToStrings() {
        parser.add("contract.yml", """
                asyncapi: 3.0.0
                channels:
                  on:
                    address: off
                    messages:
                      yes: {name: Yes}
                      timestamp: {name: 2026-01-01}
                      typed: {name: !!str true}
                      bool: {name: !!bool true}
                      num: {name: 0o12}
                      nil: {name: null}
                      exp: {name: 2e3}
                """);
        parser.add("contract.json", """
                {"asyncapi":"3.0.0","channels":{"on":{"address":"off","messages":{
                  "yes":{"name":"Yes"},"timestamp":{"name":"2026-01-01"},"typed":{"name":"true"},
                  "bool":{"name":true},"num":{"name":10},"nil":{"name":null},"exp":{"name":2e3}
                }}}}
                """);
        for (String path : parser.contractPaths()) {
            assertThat(parser.facts()).filteredOn(fact -> fact.contractPath().equals(path))
                    .extracting(Fact::channelId, Fact::channelAddress, Fact::messageId, Fact::messageName)
                    .containsExactlyInAnyOrder(tuple("on", "off", "yes", "Yes"),
                            tuple("on", "off", "timestamp", "2026-01-01"), tuple("on", "off", "typed", "true"),
                            tuple("on", "off", "bool", null), tuple("on", "off", "num", null),
                            tuple("on", "off", "nil", null), tuple("on", "off", "exp", null));
        }
        assertThat(parser.contractPaths()).hasSize(2);
    }

    @Test
    void v31ReplyHasOppositeDirectionItsOwnChannelAndOnlyItsSelectedMessage() {
        parser.add("contract.yml", """
                asyncapi: 3.1.0
                channels:
                  requests: {address: resource.requests, messages: {req: {name: Request}}}
                  responses:
                    messages:
                      ok: {name: Confirmed}
                      unused: {name: Other}
                operations:
                  query:
                    action: send
                    channel: {$ref: '#/channels/requests'}
                    reply: {$ref: './replies.yml#/response'}
                """);
        parser.add("replies.yml", """
                response:
                  address: {location: '$message.header#/replyTo'}
                  channel: {$ref: 'contract.yml#/channels/responses'}
                  messages: [{$ref: 'contract.yml#/channels/responses/messages/ok'}]
                """);
        assertThat(parser.facts()).extracting(Fact::operationId, Fact::direction, Fact::channelId,
                        Fact::channelAddress, Fact::messageId, Fact::messageName)
                .containsExactlyInAnyOrder(tuple("query", "SEND", "requests", "resource.requests", "req", "Request"),
                        tuple("query", "RECEIVE", "responses", null, "ok", "Confirmed"),
                        tuple(null, null, "responses", null, "unused", "Other"));
        assertThat(parser.facts()).filteredOn(Fact::reply).singleElement()
                .satisfies(fact -> assertThat(fact.locations()).contains(new Location("contract.yml", 10, 10),
                        new Location("contract.yml", 12, 12), new Location("replies.yml", 3, 3),
                        new Location("replies.yml", 4, 4), new Location("contract.yml", 6, 6)));
    }

    @Test
    void emptyRequestSelectionAndUnspecifiedReplyMessagesKeepChannelDeclarationsUnassigned() {
        parser.add("contract.yml", """
                asyncapi: 3.1.0
                channels:
                  requests: {messages: {req: {name: Request}}}
                  responses: {address: resource.responses, messages: {ok: {name: Confirmed}}}
                operations:
                  handle:
                    action: receive
                    channel: {$ref: '#/channels/requests'}
                    messages: []
                    reply: {channel: {$ref: '#/channels/responses'}}
                """);
        assertThat(parser.facts()).extracting(Fact::reply, Fact::direction, Fact::channelId,
                        Fact::channelAddress, Fact::messageName)
                .containsExactlyInAnyOrder(tuple(false, "RECEIVE", "requests", null, null),
                        tuple(true, "SEND", "responses", "resource.responses", null),
                        tuple(false, null, "requests", null, "Request"),
                        tuple(false, null, "responses", "resource.responses", "Confirmed"));
    }

    @Test
    void projectionDropsUnrelatedBranchesAndPreservesArrayIndices() {
        var root = AsyncApiDocument.parse("fixture.yaml", """
                name: project
                dependencies:
                  lib: {version: 1, checksum: abc}
                candidates:
                  - {version: 2}
                  - {name: Target}
                """);
        assertThat(root.field("dependencies")).isNull();
        assertThat(root.field("candidates").child("0")).isNull();
        assertThat(root.field("candidates").child("1").text("name")).isEqualTo("Target");
    }

    @Test
    void unsafeOrBrokenReferencesAndUnknownVersionsProduceNoSpeculativeFields() {
        parser.add("broken.yaml", """
                asyncapi: 2.6.0
                channels:
                  updates:
                    publish:
                      message:
                        oneOf:
                          - {$ref: 'missing.yml#/SomeName'}
                          - {$ref: 'file:///outside.yml#/leak'}
                          - {$ref: 'https://host/remote.json#/leak'}
                          - {$ref: '../outside.yml#/leak'}
                          - {$ref: '#/components/messages/cycle'}
                components:
                  messages:
                    cycle: {$ref: '#/components/messages/cycle'}
                """);
        parser.add("outside.yml", "leak: {name: Unsafe}");
        parser.add("future.json", """
                {"asyncapi":"4.0.0","channels":{"unknown":{}}}
                """);
        parser.add("malformed.yaml", "asyncapi: 3.0.0\noperations: [[[");
        parser.add("duplicated.yaml", "asyncapi: 2.6.0\nchannels: {a: {}}\nchannels: {b: {}}");
        assertThat(parser.facts()).extracting(Fact::contractPath, Fact::channelAddress, Fact::direction, Fact::messageName)
                .containsExactly(tuple("broken.yaml", "updates", "RECEIVE", null));
    }

    @Test
    void unboundChannelIdsAndUnselectedMessagesDoNotBecomeAddressesOrOperationMessages() {
        parser.add("contract.yaml", """
                asyncapi: 3.0.0
                channels:
                  channelId:
                    messages:
                      slotId: {payload: {type: string}}
                operations:
                  unknown:
                    action: other
                    channel: {$ref: '#/channels/channelId'}
                    messages: [{$ref: '#/components/messages/outside'}]
                components:
                  messages: {outside: {name: Unrelated}}
                """);
        assertThat(parser.facts()).extracting(Fact::operationId, Fact::direction, Fact::channelId,
                        Fact::channelAddress, Fact::messageName)
                .containsExactlyInAnyOrder(tuple("unknown", null, "channelId", null, null),
                        tuple(null, null, "channelId", null, null));
    }
}
