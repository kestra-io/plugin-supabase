package io.kestra.plugin.supabase;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpHeaders;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.http.HttpRequest;
import io.kestra.core.http.client.HttpClient;
import io.kestra.core.http.client.configurations.HttpConfiguration;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
public abstract class AbstractSupabaseConnection extends Task {

    @Schema(
        title = "Supabase project URL",
        description = """
            Base project URL (e.g., `https://your-project.supabase.com`); the API base path is appended automatically if missing."""
    )
    @NotNull
    @PluginProperty(group = "connection")
    protected Property<String> url;

    @Schema(
        title = "Supabase API key",
        description = """
            API key sent in Authorization and apikey headers; use service_role for writes and elevated policies."""
    )
    @ToString.Exclude
    @NotNull
    @PluginProperty(secret = true, group = "connection")
    protected Property<String> apiKey;

    @Schema(
        title = "HTTP request options",
        description = """
            Optional HTTP client configuration such as timeouts, proxy, and SSL settings."""
    )
    @Builder.Default
    @PluginProperty(group = "advanced")
    protected HttpConfiguration options = HttpConfiguration.builder().build();

    protected HttpClient client(RunContext runContext) throws IllegalVariableEvaluationException, MalformedURLException, URISyntaxException {
        return client(runContext, this.options);
    }

    protected HttpClient client(RunContext runContext, HttpConfiguration configuration)
        throws IllegalVariableEvaluationException, MalformedURLException, URISyntaxException {
        return HttpClient.builder()
            .configuration(configuration)
            .runContext(runContext)
            .build();
    }

    protected String normalizeBaseUrl(RunContext runContext, String apiSuffix) throws IllegalVariableEvaluationException {
        var rUrl = runContext.render(this.url).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'url'"));

        var cleanUrl = rUrl.replaceAll("/+$", "");
        if (!cleanUrl.endsWith(apiSuffix)) {
            cleanUrl = cleanUrl + apiSuffix;
        }
        return cleanUrl;
    }

    protected Map<String, List<String>> baseConnectionHeaders(RunContext runContext) throws IllegalVariableEvaluationException {
        var rApiKey = runContext.render(this.apiKey).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'apiKey'"));

        var headers = new HashMap<String, List<String>>();
        headers.put("apikey", List.of(rApiKey));
        headers.put("Authorization", List.of("Bearer " + rApiKey));
        return headers;
    }

    protected HttpRequest.HttpRequestBuilder baseConnectionRequest(RunContext runContext, String apiSuffix, String endpoint)
        throws IllegalVariableEvaluationException, URISyntaxException {
        var baseUrl = normalizeBaseUrl(runContext, apiSuffix);
        var fullUrl = baseUrl + (endpoint.startsWith("/") ? endpoint : "/" + endpoint);

        return HttpRequest.builder()
            .uri(new URI(fullUrl))
            .headers(HttpHeaders.of(baseConnectionHeaders(runContext), (a, b) -> true));
    }
}
