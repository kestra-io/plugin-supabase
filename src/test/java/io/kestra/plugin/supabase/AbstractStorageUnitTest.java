package io.kestra.plugin.supabase;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class AbstractStorageUnitTest {
    @Inject
    private RunContextFactory runContextFactory;

    @Test
    void normalizeStorageBaseUrl_handlesVariousFormats() throws Exception {
        var runContext = runContextFactory.of();
        var urls = List.of(
            "https://xyz.supabase.co",
            "https://xyz.supabase.co/",
            "https://xyz.supabase.co/storage/v1",
            "https://xyz.supabase.co/storage/v1/",
            "https://xyz.supabase.co/storage/v1///"
        );

        for (var inputUrl : urls) {
            var task = StorageListBuckets.builder()
                .url(Property.ofValue(inputUrl))
                .apiKey(Property.ofValue("dummy-key"))
                .build();

            var normalized = task.normalizeStorageBaseUrl(runContext);
            assertThat("Failed for URL: " + inputUrl, normalized, is("https://xyz.supabase.co/storage/v1"));
        }
    }

    @Test
    void baseRequest_doesNotExposeSchemaOrJsonContentTypeHeaders() throws Exception {
        var runContext = runContextFactory.of();
        var task = StorageDownload.builder()
            .url(Property.ofValue("https://xyz.supabase.co"))
            .apiKey(Property.ofValue("test-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("summary.csv"))
            .build();

        var request = task.baseRequest(runContext, "/object/reports/summary.csv").build();
        var headers = request.getHeaders();

        assertThat(request.getUri().toString(), is("https://xyz.supabase.co/storage/v1/object/reports/summary.csv"));
        assertThat(headers.firstValue("apikey").orElse(null), is("test-key"));
        assertThat(headers.firstValue("Authorization").orElse(null), is("Bearer test-key"));
        assertThat(headers.firstValue("Accept-Profile").orElse(null), is(nullValue()));
        assertThat(headers.firstValue("Content-Profile").orElse(null), is(nullValue()));
        assertThat(headers.firstValue("Content-Type").orElse(null), is(nullValue()));
    }

    @Test
    void buildObjectEndpoint_encodesSegmentsAndNormalizesSlashes() {
        var task = StorageListBuckets.builder()
            .url(Property.ofValue("https://xyz.supabase.co"))
            .apiKey(Property.ofValue("test-key"))
            .build();

        var endpoint = task.buildObjectEndpoint("/object", "my bucket", "/2026/my report #1.csv/", "path");
        assertThat(endpoint, is("/object/my%20bucket/2026/my%20report%20%231.csv"));
    }

    @Test
    void buildObjectEndpoint_rejectsDotSegmentsAndInvalidBuckets() {
        var task = StorageListBuckets.builder()
            .url(Property.ofValue("https://xyz.supabase.co"))
            .apiKey(Property.ofValue("test-key"))
            .build();

        var bucketDotErr = assertThrows(
            IllegalArgumentException.class,
            () -> task.buildObjectEndpoint("/object", "..", "file.csv", "path")
        );
        assertThat(bucketDotErr.getMessage(), containsString("bucket"));

        var bucketSingleDotErr = assertThrows(
            IllegalArgumentException.class,
            () -> task.buildObjectEndpoint("/object", ".", "file.csv", "path")
        );
        assertThat(bucketSingleDotErr.getMessage(), containsString("bucket"));

        var bucketSlashErr = assertThrows(
            IllegalArgumentException.class,
            () -> task.buildObjectEndpoint("/object", "a/b", "file.csv", "path")
        );
        assertThat(bucketSlashErr.getMessage(), containsString("bucket"));

        var pathTraversalErr = assertThrows(
            IllegalArgumentException.class,
            () -> task.buildObjectEndpoint("/object", "reports", "../other-bucket/file.csv", "destination")
        );
        assertThat(pathTraversalErr.getMessage(), containsString("destination"));

        var singleDotPathErr = assertThrows(
            IllegalArgumentException.class,
            () -> task.buildObjectEndpoint("/object", "reports", "folder/./file.csv", "path")
        );
        assertThat(singleDotPathErr.getMessage(), containsString("path"));
    }

    @Test
    void buildFullSignedUrl_prefixesRelativeAndAvoidsDoubleStoragePrefix() {
        var storageBase = "https://xyz.supabase.co/storage/v1";

        assertThat(
            StorageCreateSignedUrl.buildFullSignedUrl(storageBase, "/object/sign/reports/a.csv?token=abc"),
            is("https://xyz.supabase.co/storage/v1/object/sign/reports/a.csv?token=abc")
        );
        assertThat(
            StorageCreateSignedUrl.buildFullSignedUrl(storageBase, "object/sign/reports/a.csv?token=abc"),
            is("https://xyz.supabase.co/storage/v1/object/sign/reports/a.csv?token=abc")
        );
        assertThat(
            StorageCreateSignedUrl.buildFullSignedUrl(storageBase, "/storage/v1/object/sign/reports/a.csv?token=abc"),
            is("https://xyz.supabase.co/storage/v1/object/sign/reports/a.csv?token=abc")
        );
        assertThat(
            StorageCreateSignedUrl.buildFullSignedUrl(storageBase, "https://cdn.supabase.co/storage/v1/object/sign/reports/a.csv?token=abc"),
            is("https://cdn.supabase.co/storage/v1/object/sign/reports/a.csv?token=abc")
        );
    }
}
