package kz.kazdream.archmind.analysis.asyncapi;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiDocument.Value;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Fact;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Location;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Resolves one contract against snapshot-local documents, with bounded work and output per contract. */
final class AsyncApiExtraction {
    private static final Logger LOGGER = LoggerFactory.getLogger(AsyncApiExtraction.class);
    private static final int MAX_FACTS = 4_096;
    private static final int WORK_BUDGET = 65_536;
    private final Map<String, Value> documents;
    private final List<Fact> facts = new ArrayList<>();
    private int remaining = WORK_BUDGET;

    AsyncApiExtraction(Map<String, Value> documents) {
        this.documents = documents;
    }

    List<Fact> extract(String path, Value root, int version) {
        try {
            if (version == 2) {
                versionTwo(path, root);
            } else {
                versionThree(path, root);
            }
            return facts;
        } catch (ExpansionLimit exceeded) {
            LOGGER.warn("Skipping AsyncAPI contract at {} because its extraction limit was exceeded", path);
            return List.of();
        }
    }

    private void add(Fact fact) {
        if (facts.size() >= MAX_FACTS) {
            throw new ExpansionLimit();
        }
        spend(1 + fact.locations().size() + (length(fact.operationId()) + length(fact.channelId())
                + length(fact.channelAddress()) + length(fact.messageId()) + length(fact.messageName())) / 32);
        facts.add(fact);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }

    private void spend(int cost) {
        remaining -= cost;
        if (remaining < 0) {
            throw new ExpansionLimit();
        }
    }

    private static final class ExpansionLimit extends RuntimeException {}

    private void versionTwo(String path, Value doc) {
        doc.entries("channels").forEach((id, declaration) -> {
            if (!validKey(id) || declaration.fields == null) {
                return;
            }
            var channelEvidence = new LinkedHashSet<Location>();
            Value channel = resolve(declaration, channelEvidence);
            int previous = facts.size();
            if (channel != null) {
                for (String verb : List.of("publish", "subscribe")) {
                    Value operation = channel.field(verb);
                    if (operation == null) {
                        continue;
                    }
                    var evidence = new LinkedHashSet<>(channelEvidence);
                    Value definition = resolve(operation, evidence);
                    if (definition == null) {
                        continue;
                    }
                    // AsyncAPI 2 verbs describe what a peer can do, from the opposite side of the channel.
                    var row = new Operation(path, read(definition, "operationId", evidence),
                            verb.equals("subscribe") ? "SEND" : "RECEIVE", id, id);
                    Value msg = resolve(definition.field("message"), evidence);
                    if (msg != null && msg.field("oneOf") != null && msg.field("oneOf").elements != null) {
                        int before = facts.size();
                        for (Value alternative : msg.field("oneOf").elements) {
                            addMessage(row, null, alternative, evidence);
                        }
                        if (facts.size() == before) {
                            add(row.fact(null, null, evidence));
                        }
                    } else {
                        add(msg == null ? row.fact(null, null, evidence)
                                : row.fact(read(msg, "messageId", evidence), read(msg, "name", evidence), evidence));
                    }
                }
            }
            if (facts.size() == previous) {
                add(new Operation(path, null, null, id, id).fact(null, null, channelEvidence));
            }
        });
    }

    private void versionThree(String path, Value doc) {
        Map<String, Value> channels = doc.entries("channels");
        Map<Value, String> ids = new HashMap<>();
        channels.forEach((id, value) -> {
            if (validKey(id) && value.fields != null) {
                ids.put(value, id);
            }
        });

        doc.entries("operations").forEach((id, declaration) -> {
            if (!validKey(id) || declaration.fields == null) {
                return;
            }
            var evidence = new LinkedHashSet<Location>();
            Value operation = resolve(declaration, evidence);
            if (operation == null) {
                add(new Operation(path, id, null, null, null).fact(null, null, evidence));
                return;
            }
            String action = read(operation, "action", evidence);
            String direction = "send".equals(action) || "receive".equals(action) ? action.toUpperCase(Locale.ROOT) : null;
            operationChannel(path, id, direction, operation, ids, new LinkedHashSet<>(evidence), false);
            Value reply = resolve(operation.field("reply"), evidence);
            if (reply != null) {
                String reverse = switch (direction) {
                    case "SEND" -> "RECEIVE";
                    case "RECEIVE" -> "SEND";
                    case null, default -> null;
                };
                operationChannel(path, id, reverse, reply, ids, evidence, true);
            }
        });

        Map<String, Set<String>> assigned = new HashMap<>();
        for (Fact fact : facts) {
            if (fact.channelId() != null) {
                assigned.computeIfAbsent(fact.channelId(), ignored -> new HashSet<>()).add(fact.messageId());
            }
        }
        channels.forEach((id, declaration) -> {
            if (!ids.containsKey(declaration)) {
                return;
            }
            var evidence = new LinkedHashSet<Location>();
            Value channel = resolve(declaration, evidence);
            var row = new Operation(path, null, null, id, channel == null ? null : read(channel, "address", evidence));
            int before = facts.size();
            if (channel != null) {
                Set<String> selected = assigned.getOrDefault(id, Set.of());
                var slots = channel.entries("messages");
                spend(slots.size());
                slots.forEach((key, slot) -> {
                    if (validKey(key) && !selected.contains(key)) {
                        addMessage(row, key, slot, evidence);
                    }
                });
            }
            if (!assigned.containsKey(id) && facts.size() == before) {
                add(row.fact(null, null, evidence));
            }
        });
    }

    private void operationChannel(String path, String operationId, String direction, Value definition,
                                  Map<Value, String> channels, Set<Location> evidence, boolean reply) {
        Value channelSlot = referencedSlot(definition.field("channel"), channels, evidence, value -> true);
        String channelId = channels.get(channelSlot);
        Value channel = channelId == null ? null : resolve(channelSlot, evidence);
        String address = null;
        if (reply && definition.field("address") != null) {
            Value runtimeAddress = resolve(definition.field("address"), evidence);
            if (runtimeAddress != null) {
                read(runtimeAddress, "location", evidence);
            }
        } else if (channel != null) {
            address = read(channel, "address", evidence);
        }
        var row = new Operation(path, operationId, direction, channelId, address, reply);
        emitV3Messages(row, channel, definition.field("messages"), evidence,
                value -> value == channelSlot || !channels.containsKey(value));
    }

    private void emitV3Messages(Operation row, Value channel, Value selection, Set<Location> evidence,
                                Predicate<Value> withinChannel) {
        int before = facts.size();
        if (channel != null) {
            Map<String, Value> slots = channel.entries("messages");
            spend(slots.size());
            if (selection == null && !row.reply()) {
                slots.forEach((id, slot) -> {
                    if (validKey(id)) {
                        addMessage(row, id, slot, evidence);
                    }
                });
            } else if (selection != null && selection.elements != null) {
                Map<Value, String> allowed = new HashMap<>();
                slots.forEach((id, slot) -> {
                    if (validKey(id)) {
                        allowed.put(slot, id);
                    }
                });
                spend(selection.elements.size());
                for (Value selector : selection.elements) {
                    var selectedEvidence = new LinkedHashSet<>(evidence);
                    Value slot = referencedSlot(selector, allowed, selectedEvidence, withinChannel);
                    if (allowed.containsKey(slot)) {
                        addMessage(row, allowed.get(slot), slot, selectedEvidence);
                    }
                }
            }
        }
        if (facts.size() == before) {
            add(row.fact(null, null, evidence));
        }
    }

    private void addMessage(Operation row, String slotId, Value input, Set<Location> evidence) {
        var messageEvidence = new LinkedHashSet<>(evidence);
        Value message = resolve(input, messageEvidence);
        if (message != null) {
            String id = slotId == null ? read(message, "messageId", messageEvidence) : slotId;
            add(row.fact(id, read(message, "name", messageEvidence), messageEvidence));
        } else if (slotId != null && input != null && input.fields != null) {
            add(row.fact(slotId, null, messageEvidence));
        }
    }

    private Value resolve(Value value, Set<Location> evidence) {
        Set<Value> visited = new HashSet<>();
        while (value != null && value.fields != null && visited.size() < 64 && visited.add(value)) {
            spend(1);
            evidence.add(value.location);
            if (value.field("$ref") == null) {
                return value;
            }
            value = target(value, evidence, new HashSet<>(), candidate -> true);
        }
        return null;
    }

    private Value referencedSlot(Value reference, Map<Value, String> slots, Set<Location> evidence,
                                 Predicate<Value> withinChannel) {
        Set<Value> visited = new HashSet<>();
        Value slot = target(reference, evidence, visited, withinChannel);
        while (slot != null && !slots.containsKey(slot)) {
            evidence.add(slot.location);
            slot = target(slot, evidence, visited, withinChannel);
        }
        return slot;
    }

    /** Follows a single pointer while preserving the identity of its final channel or message slot. */
    private Value target(Value reference, Set<Location> evidence, Set<Value> visited, Predicate<Value> withinChannel) {
        if (reference == null || visited.size() >= 64 || !visited.add(reference)) {
            return null;
        }
        String ref = read(reference, "$ref", evidence);
        if (ref == null) {
            return null;
        }
        try {
            spend(1 + ref.length() / 32);
            URI uri = URI.create(ref);
            String relative = uri.getPath();
            if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null || relative == null
                    || relative.startsWith("/") || relative.contains("\\") || ref.startsWith("//")) {
                return null;
            }
            String source = reference.location.path();
            String path = relative.isEmpty() ? source : Path.of(source).resolveSibling(relative).normalize().toString();
            Value result = AsyncApiParser.repositoryPath(path) ? documents.get(path) : null;
            String pointer = uri.getFragment();
            if (pointer == null || pointer.isEmpty()) {
                return result != null && withinChannel.test(result) ? result : null;
            }
            if (!pointer.startsWith("/")) {
                return null;
            }
            for (String token : pointer.substring(1).split("/", -1)) {
                spend(1);
                if (result == null || !withinChannel.test(result) || token.matches(".*~(?:[^01]|$).*")) {
                    return null;
                }
                while (result != null && result.field("$ref") != null) {
                    evidence.add(result.location);
                    result = target(result, evidence, visited, withinChannel);
                }
                if (result == null) {
                    return null;
                }
                result = result.child(token.replace("~1", "/").replace("~0", "~"));
            }
            return result != null && withinChannel.test(result) ? result : null;
        } catch (IllegalArgumentException invalidReference) {
            return null;
        }
    }

    private static boolean validKey(String value) {
        return !value.isBlank() && !value.startsWith("x-");
    }

    private String read(Value object, String field, Set<Location> evidence) {
        Value value = object.field(field);
        if (value != null && value.text != null) {
            spend(1);
            evidence.add(value.location);
            return value.text;
        }
        return null;
    }

    private record Operation(String path, String id, String direction, String channel, String address, boolean reply) {
        Operation(String path, String id, String direction, String channel, String address) {
            this(path, id, direction, channel, address, false);
        }

        Fact fact(String messageId, String message, Set<Location> evidence) {
            return new Fact(path, id, direction, channel, address, messageId, message, reply, List.copyOf(evidence));
        }
    }
}
