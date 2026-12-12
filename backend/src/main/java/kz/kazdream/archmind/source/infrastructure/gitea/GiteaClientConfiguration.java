package kz.kazdream.archmind.source.infrastructure.gitea;

import java.net.http.HttpClient;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class GiteaClientConfiguration {

    @Bean
    SourceRepositoryClient giteaClient(@Qualifier("giteaRestClient") RestClient client, GiteaProperties properties) {
        return new RestClientGiteaClient(client, installation(properties.apiBaseUrl()));
    }

    @Bean
    RepositoryDiscoveryClient giteaDiscovery(@Qualifier("giteaRestClient") RestClient client, GiteaProperties properties) {
        return new GiteaOrganizationDiscovery(client, properties.apiBaseUrl());
    }

    static java.net.URI installation(java.net.URI apiBaseUrl) {
        return apiBaseUrl.resolve(apiBaseUrl.getRawPath().replaceFirst("/api/v1/?$", "/"));
    }

    @Bean
    RestClient giteaRestClient(GiteaProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        RestClient.Builder configured = RestClient.builder()
                .baseUrl(properties.apiBaseUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
        if (!properties.accessToken().isBlank()) {
            configured.defaultHeader(HttpHeaders.AUTHORIZATION, "token " + properties.accessToken());
        }
        return configured.build();
    }
}
