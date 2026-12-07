package io.kestra.plugin.supabase;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicReference;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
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
@Schema(
    title = "Download a file from Supabase Storage",
    description = """
        Streams an object from a Supabase Storage bucket directly into Kestra internal storage via GET /storage/v1/object/{bucket}/{path}."""
)
@Plugin(
    examples = {
        @Example(
            title = "Download a file from a Supabase bucket into Kestra internal storage",
            full = true,
            code = """
                id: supabase_storage_download
                namespace: company.team

                tasks:
                  - id: download_file
                    type: io.kestra.plugin.supabase.StorageDownload
                    url: https://your-project.supabase.com
                    apiKey: "{{ secret('SUPABASE_API_KEY') }}"
                    bucket: reports
                    path: daily/summary.csv
                """
        )
    }
)
public class StorageDownload extends AbstractStorage implements RunnableTask<StorageDownload.Output> {

    @Schema(
        title = "Source bucket name",
        description = """
            Name of the source Supabase Storage bucket."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> bucket;

    @Schema(
        title = "Object path",
        description = """
            Path of the object inside the bucket (e.g., `folder/file.csv`); dot segments `.` and `..` are rejected."""
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> path;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rBucket = runContext.render(this.bucket).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'bucket'"));
        var rPath = runContext.render(this.path).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'path'"));

        var endpoint = buildObjectEndpoint("/object", rBucket, rPath, "path");
        var storedUri = new AtomicReference<URI>();
        var contentTypeRef = new AtomicReference<String>();
        var fileName = extractFileName(rPath);

        try (var client = this.client(runContext)) {
            var request = baseRequest(runContext, endpoint)
                .method("GET")
                .build();

            client.request(request, response ->
            {
                contentTypeRef.set(response.contentType());
                try (var bodyStream = response.getBody()) {
                    storedUri.set(runContext.storage().putFile(bodyStream, fileName));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }

        var resultUri = storedUri.get();
        var size = runContext.storage().getAttributes(resultUri).getSize();

        return Output.builder()
            .uri(resultUri)
            .size(size)
            .contentType(contentTypeRef.get())
            .build();
    }

    private static String extractFileName(String objectPath) {
        var trimmed = objectPath.replaceAll("/+$", "");
        var lastSlash = trimmed.lastIndexOf('/');
        var name = lastSlash >= 0 ? trimmed.substring(lastSlash + 1) : trimmed;
        var sanitized = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return sanitized.isBlank() ? "download" : sanitized;
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Internal storage URI of the downloaded file",
            description = """
                Kestra internal storage URI where the downloaded object is stored."""
        )
        private final URI uri;

        @Schema(
            title = "Downloaded file size in bytes",
            description = """
                Size in bytes of the downloaded object."""
        )
        private final Long size;

        @Schema(
            title = "Content type returned by Supabase Storage",
            description = """
                MIME type from the HTTP response Content-Type header."""
        )
        private final String contentType;
    }
}
