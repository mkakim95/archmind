package kz.kazdream.archmind.capability.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KafkaClusterNamespaceTest {

    @Test
    void normalizesOrderingDuplicatesCaseAndIpv6() {
        var left = KafkaClusterNamespace.fromConfiguration(
                "Broker-B:9093,broker-a:9092,[2001:0DB8::1]:9094,broker-a:9092");
        var right = KafkaClusterNamespace.fromConfiguration(
                "[2001:0db8:0000:0000:0000:0000:0000:0001]:9094,broker-a:9092,broker-b:9093");

        assertThat(left).isPresent().isEqualTo(right);
    }

    @Test
    void refusesToInventTheKafkaDefaultPort() {
        assertThat(KafkaClusterNamespace.fromConfiguration("broker-a"))
                .isEmpty();
    }

    @Test
    void rejectsAmbiguousUnbracketedIpv6() {
        assertThat(KafkaClusterNamespace.fromConfiguration("2001:db8::1:9092"))
                .isEmpty();
    }

    @Test
    void rejectsInvalidBracketedIpv6() {
        assertThat(KafkaClusterNamespace.fromConfiguration("[2001:::1]:9092"))
                .isEmpty();
    }
}
