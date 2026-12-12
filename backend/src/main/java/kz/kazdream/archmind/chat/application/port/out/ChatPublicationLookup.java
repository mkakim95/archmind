package kz.kazdream.archmind.chat.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Opaque, ordered publication and projection identities for the selected services. */
public interface ChatPublicationLookup {
    List<String> revisions(Set<UUID> serviceIds);
}
