package kz.kazdream.archmind.capability.kafka;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeSet;
import kz.kazdream.archmind.linking.domain.StableHash;

/** Kafka capability-specific normalization of explicit bootstrap endpoints. */
public final class KafkaClusterNamespace {

    public static final String BOOTSTRAP_SERVERS_PROPERTY = "spring.kafka.bootstrap-servers";

    private KafkaClusterNamespace() {}

    public static Optional<String> fromConfiguration(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        TreeSet<String> endpoints = new TreeSet<>();
        for (String candidate : value.split(",")) {
            String normalized = normalizeEndpoint(candidate);
            if (normalized == null) {
                return Optional.empty();
            }
            endpoints.add(normalized);
        }
        if (endpoints.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(StableHash.sha256(String.join(",", endpoints)));
    }

    private static String normalizeEndpoint(String candidate) {
        String value = candidate == null ? "" : candidate.strip().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.contains("://") || value.contains("/")
                || value.contains("?") || value.contains("#")) {
            return null;
        }
        String host;
        String portText;
        if (value.startsWith("[")) {
            int closing = value.indexOf(']');
            if (closing < 2 || closing + 2 >= value.length()
                    || value.charAt(closing + 1) != ':') {
                return null;
            }
            host = value.substring(1, closing);
            portText = value.substring(closing + 2);
            if (!host.contains(":")) {
                return null;
            }
            String normalizedIpv6 = normalizeIpv6(host);
            if (normalizedIpv6 == null) {
                return null;
            }
            host = "[" + normalizedIpv6 + "]";
        } else {
            int colon = value.lastIndexOf(':');
            if (colon < 1 || colon == value.length() - 1
                    || value.indexOf(':') != colon) {
                // Kafka endpoints intentionally require an explicit port; :9092 is not invented.
                return null;
            }
            host = value.substring(0, colon);
            portText = value.substring(colon + 1);
            if (!host.matches("[a-z0-9._-]+")) {
                return null;
            }
        }
        try {
            int port = Integer.parseInt(portText);
            return port >= 1 && port <= 65535 ? host + ":" + port : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String normalizeIpv6(String host) {
        if (host.contains("%")) {
            return null;
        }
        try {
            InetAddress parsed = InetAddress.getByName(host);
            if (!(parsed instanceof Inet6Address)) {
                return null;
            }
            byte[] address = parsed.getAddress();
            StringBuilder canonical = new StringBuilder(39);
            for (int index = 0; index < address.length; index += 2) {
                if (canonical.length() > 0) {
                    canonical.append(':');
                }
                int group = (Byte.toUnsignedInt(address[index]) << 8)
                        | Byte.toUnsignedInt(address[index + 1]);
                canonical.append(Integer.toHexString(group));
            }
            return canonical.toString();
        } catch (UnknownHostException ignored) {
            return null;
        }
    }
}
