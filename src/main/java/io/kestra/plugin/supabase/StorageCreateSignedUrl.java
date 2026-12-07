package io.kestra.plugin.supabase;

import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;

import io.kestra.core.http.HttpRequest;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.JacksonMapper;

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
@Schema(
    title = "Create a signed URL for a Supabase Storage object",
    description = """
        Generates a temporary signed download URL via POST /storage/v1/object/sign/{bucket}/{path} and prefixes it with the project storage URL."""
)
@Plugin(
    examples = {
        @Example(
            title = "Create a signed URL valid for 1 hour",
            full = true,
            code = """
                id: supabase_storage_signed_url
                namespace: company.team

                tasks:
                  - id: sign_url
                    type: io.kestra.plugin.supabase.StorageCreateSignedUrl
                    url: https://your-project.supabase.com
                    apiKey: "{{ secret('SUPABASE_API_KEY') }}"
                    bucket: reports
                    path: daily/summary.csv
                    expiresIn: 3600
                """
        )
    }
)
public class StorageCreateSignedUrl extends AbstractStorage implements RunnableTask<StorageCreateSignedUrl.Output> {

    @Schema(
        title = "Bucket name",
        description = """
            Name of the Supabase Storage bucket."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> bucket;

    @Schema(
        title = "Object path",
        description = """
            Path of the object inside the bucket; dot segments `.` and `..` are rejected."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> path;

    @Schema(
        title = "Expiration in seconds",
        description = """
            Duration in seconds before the signed URL expires (minimum 1 second)."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<Integer> expiresIn;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rBucket = runContext.render(this.bucket).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'bucket'"));
        var rPath = runContext.render(this.path).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'path'"));
        var rExpiresIn = runContext.render(this.expiresIn).as(Integer.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'expiresIn'"));
        if (rExpiresIn < 1) {
            throw new IllegalArgumentException("Invalid 'expiresIn' value: must be at least 1 second, got " + rExpiresIn);
        }

        var endpoint = buildObjectEndpoint("/object/sign", rBucket, rPath, "path");
        var jsonBody = JacksonMapper.ofJson().writeValueAsString(Map.of("expiresIn", rExpiresIn));

        try (var client = this.client(runContext)) {
            var request = baseRequest(runContext, endpoint)
                .method("POST")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .body(
                    HttpRequest.StringRequestBody.builder()
                        .content(jsonBody)
                        .contentType("application/json")
                        .build()
                )
                .build();

            var response = client.request(request, String.class);
            var responseBody = response.getBody();
            if (responseBody == null || responseBody.isBlank()) {
                throw new IllegalStateException(
                    "Empty response from Supabase Storage sign endpoint for bucket '" + rBucket + "' and path '" + rPath + "'"
                );
            }

            var parsed = JacksonMapper.ofJson().readValue(responseBody, new TypeReference<Map<String, Object>>() {
            });

            var rawSignedUrl = parsed.get("signedURL") != null
                ? String.valueOf(parsed.get("signedURL"))
                : (parsed.get("signedUrl") != null ? String.valueOf(parsed.get("signedUrl")) : null);

            if (rawSignedUrl == null || rawSignedUrl.isBlank()) {
                throw new IllegalStateException("Supabase Storage sign endpoint did not return a 'signedURL' field");
            }

            var storageBaseUrl = normalizeStorageBaseUrl(runContext);
            var fullSignedUrl = buildFullSignedUrl(storageBaseUrl, rawSignedUrl);

            return Output.builder()
                .signedUrl(fullSignedUrl)
                .build();
        }
    }

    static String buildFullSignedUrl(String storageBaseUrl, String rawSignedUrl) {
        if (rawSignedUrl.startsWith("http://") || rawSignedUrl.startsWith("https://")) {
            return rawSignedUrl;
        }
        if (rawSignedUrl.startsWith(STORAGE_V1_PATH + "/") || rawSignedUrl.equals(STORAGE_V1_PATH)) {
            var projectRoot = storageBaseUrl.substring(0, storageBaseUrl.length() - STORAGE_V1_PATH.length());
            return projectRoot + rawSignedUrl;
        }
        return storageBaseUrl + (rawSignedUrl.startsWith("/") ? rawSignedUrl : "/" + rawSignedUrl);
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Full signed URL for downloading the object",
            description = """
                Directly usable signed URL prefixed with the project URL and `/storage/v1`."""
        )
        private final String signedUrl;
    }
}
