package io.kestra.plugin.supabase;

import java.net.URI;

import io.kestra.core.http.HttpRequest;
import io.kestra.core.http.client.HttpClientResponseException;
import io.kestra.core.http.client.configurations.HttpConfiguration;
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
    title = "Upload a file to Supabase Storage",
    description = """
        Streams a file from Kestra internal storage to a Supabase Storage bucket via POST /storage/v1/object/{bucket}/{path}."""
)
@Plugin(
    examples = {
        @Example(
            title = "Upload a file from internal storage to a Supabase bucket",
            full = true,
            code = """
                id: supabase_storage_upload
                namespace: company.team

                inputs:
                  - id: file
                    type: FILE

                tasks:
                  - id: upload_file
                    type: io.kestra.plugin.supabase.StorageUpload
                    url: https://your-project.supabase.com
                    apiKey: "{{ secret('SUPABASE_API_KEY') }}"
                    bucket: reports
                    destination: daily/summary.csv
                    from: "{{ inputs.file }}"
                    contentType: text/csv
                    upsert: true
                """
        )
    }
)
public class StorageUpload extends AbstractStorage implements RunnableTask<StorageUpload.Output> {

    @Schema(
        title = "Target bucket name",
        description = """
            Name of the target Supabase Storage bucket."""
    )
    @NotNull
    @PluginProperty(group = "destination")
    private Property<String> bucket;

    @Schema(
        title = "Destination path",
        description = """
            Object path inside the bucket (e.g., `folder/file.csv`); dot segments `.` and `..` are rejected."""
    )
    @NotNull
    @PluginProperty(group = "destination")
    private Property<String> destination;

    @Schema(
        title = "Source file URI",
        description = """
            Kestra internal storage URI (`kestra://...`) of the file to upload."""
    )
    @NotNull
    @PluginProperty(internalStorageURI = true, group = "source")
    private Property<String> from;

    @Schema(
        title = "Content type",
        description = """
            MIME type of the uploaded object; defaults to `application/octet-stream`."""
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<String> contentType = Property.ofValue("application/octet-stream");

    @Schema(
        title = "Upsert existing object",
        description = """
            When true, overwrites an existing object at the destination path via the `x-upsert: true` header."""
    )
    @Builder.Default
    @PluginProperty(group = "destination")
    private Property<Boolean> upsert = Property.ofValue(false);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rBucket = runContext.render(this.bucket).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'bucket'"));
        var rDestination = runContext.render(this.destination).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Missing required property 'destination'"));
        var rFrom = URI.create(
            runContext.render(this.from).as(String.class)
                .orElseThrow(() -> new IllegalArgumentException("Missing required property 'from'"))
        );
        var rContentType = runContext.render(this.contentType).as(String.class).orElse("application/octet-stream");
        var rUpsert = runContext.render(this.upsert).as(Boolean.class).orElse(false);

        var fileSize = runContext.storage().getAttributes(rFrom).getSize();
        var endpoint = buildObjectEndpoint("/object", rBucket, rDestination, "destination");
        var cleanPath = rDestination.replaceAll("^/+", "").replaceAll("/+$", "");
        var baseOptions = this.options != null ? this.options : HttpConfiguration.builder().build();
        var uploadOptions = baseOptions.toBuilder()
            .auth(baseOptions.getAuth())
            .allowFailed(Property.ofValue(true))
            .build();

        try (
            var client = this.client(runContext, uploadOptions);
            var inputStream = runContext.storage().getFile(rFrom)
        ) {
            var request = baseRequest(runContext, endpoint)
                .method("POST")
                .addHeader("Content-Type", rContentType)
                .addHeader("x-upsert", String.valueOf(rUpsert))
                .body(
                    HttpRequest.InputStreamRequestBody.builder()
                        .content(inputStream)
                        .contentType(rContentType)
                        .build()
                )
                .build();

            var response = client.request(request, String.class);
            var statusCode = response.getStatus().getCode();
            if (statusCode >= 400) {
                throw new HttpClientResponseException(
                    "Failed to upload to bucket '" + rBucket + "' with response code '" + statusCode + "' and body: " + response.getBody(),
                    response
                );
            }

            return Output.builder()
                .bucket(rBucket)
                .path(cleanPath)
                .size(fileSize)
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Target bucket name",
            description = """
                Name of the Supabase Storage bucket where the file was uploaded."""
        )
        private final String bucket;

        @Schema(
            title = "Destination path inside the bucket",
            description = """
                Normalized object path inside the bucket."""
        )
        private final String path;

        @Schema(
            title = "Uploaded file size in bytes",
            description = """
                Size in bytes of the uploaded object."""
        )
        private final Long size;
    }
}
