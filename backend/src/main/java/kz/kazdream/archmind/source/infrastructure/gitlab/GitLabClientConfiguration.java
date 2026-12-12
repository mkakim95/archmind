package kz.kazdream.archmind.source.infrastructure.gitlab;

import java.net.http.HttpClient;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class GitLabClientConfiguration {

    @Bean
    SourceRepositoryClient gitLabClient(GitLabProperties properties, ProviderRequestBudget budget) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        RestClient.Builder configured = RestClient.builder()
                .baseUrl(properties.apiBaseUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, "application/json");
        if (!properties.accessToken().isBlank()) {
            configured.defaultHeader("PRIVATE-TOKEN", properties.accessToken());
        }
        return new RestClientGitLabClient(configured.build(), properties.apiBaseUrl(), budget);
    }
}
