package kz.kazdream.archmind.chat.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Pins the bounds a deployment gets without configuring anything. The chat
 * endpoint spends money on every turn, so an unbound default is a defect rather
 * than a matter of taste.
 */
class ChatRateLimitPropertiesTest {

    @Test
    void theShippedConfigurationCapsChatOutOfTheBox() throws IOException {
        ChatRateLimitProperties properties = bindShippedConfiguration();

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.perClient()).isEqualTo(new RateLimitPolicy(20, Duration.ofMinutes(1)));
        assertThat(properties.global()).isEqualTo(new RateLimitPolicy(600, Duration.ofHours(1)));
    }

    private static ChatRateLimitProperties bindShippedConfiguration() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        for (PropertySource<?> source :
                new YamlPropertySourceLoader()
                        .load("application.yml", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        return Binder.get(environment)
                .bind("archmind.ai.chat.rate-limit", ChatRateLimitProperties.class)
                .orElseThrow(() -> new AssertionError(
                        "application.yml declares no archmind.ai.chat.rate-limit block"));
    }
}
