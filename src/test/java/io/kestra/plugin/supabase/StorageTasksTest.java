package io.kestra.plugin.supabase;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.tomakehurst.wiremock.WireMockServer;

import io.kestra.core.http.client.HttpClientResponseException;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.flows.Flow;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.validations.ModelValidator;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.YamlParser;

import jakarta.inject.Inject;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
class StorageTasksTest {
    @Inject
    private RunContextFactory runContextFactory;

    @Inject
    private ModelValidator modelValidator;

    private WireMockServer wireMock;
    private String baseUrl;

    @BeforeEach
    void startWireMock() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
        baseUrl = "http://127.0.0.1:" + wireMock.port();
    }

    @AfterEach
    void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @Test
    void uploadAndDownloadLifecycle() throws Exception {
        var runContext = runContextFactory.of();
        var payload = ("id,name,amount\n1,Alice,100.50\n2,Bob,250.75\n").repeat(200);
        var payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        var sourceUri = runContext.storage().putFile(new ByteArrayInputStream(payloadBytes), "summary.csv");

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/reports/daily/summary.csv"))
                .withHeader("apikey", equalTo("test-service-role-key"))
                .withHeader("Authorization", equalTo("Bearer test-service-role-key"))
                .withHeader("x-upsert", equalTo("true"))
                .withHeader("Content-Type", containing("text/csv"))
                .withHeader("Accept-Profile", absent())
                .withHeader("Content-Profile", absent())
                .withRequestBody(binaryEqualTo(payloadBytes))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"Key\":\"reports/daily/summary.csv\",\"Id\":\"mock-id\"}")
                )
        );

        wireMock.stubFor(
            get(urlEqualTo("/storage/v1/object/reports/daily/summary.csv"))
                .withHeader("apikey", equalTo("test-service-role-key"))
                .withHeader("Authorization", equalTo("Bearer test-service-role-key"))
                .withHeader("Accept-Profile", absent())
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withBody(payloadBytes)
                )
        );

        var uploadTask = StorageUpload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .destination(Property.ofValue("daily/summary.csv"))
            .from(Property.ofValue(sourceUri.toString()))
            .contentType(Property.ofValue("text/csv"))
            .upsert(Property.ofValue(true))
            .build();

        var uploadOutput = uploadTask.run(runContext);

        assertThat(uploadOutput.getBucket(), is("reports"));
        assertThat(uploadOutput.getPath(), is("daily/summary.csv"));
        assertThat(uploadOutput.getSize(), is((long) payloadBytes.length));

        var downloadTask = StorageDownload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("daily/summary.csv"))
            .build();

        var downloadOutput = downloadTask.run(runContext);

        assertThat(downloadOutput.getUri(), is(notNullValue()));
        assertThat(downloadOutput.getSize(), is((long) payloadBytes.length));
        assertThat(downloadOutput.getContentType(), containsString("text/csv"));

        try (var downloadedStream = runContext.storage().getFile(downloadOutput.getUri())) {
            var downloadedBytes = downloadedStream.readAllBytes();
            assertThat(downloadedBytes, is(payloadBytes));
        }
    }

    @Test
    void createSignedUrl_returnsUsablePrefixedUrl() throws Exception {
        var runContext = runContextFactory.of();

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/sign/reports/daily/summary.csv"))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson("{\"expiresIn\":3600}"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"signedURL\":\"/object/sign/reports/daily/summary.csv?token=mock-jwt-token\"}")
                )
        );

        var task = StorageCreateSignedUrl.builder()
            .url(Property.ofValue(baseUrl + "/"))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("daily/summary.csv"))
            .expiresIn(Property.ofValue(3600))
            .build();

        var output = task.run(runContext);

        assertThat(
            output.getSignedUrl(),
            is(baseUrl + "/storage/v1/object/sign/reports/daily/summary.csv?token=mock-jwt-token")
        );
    }

    @Test
    void createSignedUrl_emptyBodyOrMissingField_throwsIllegalStateException() {
        var runContext = runContextFactory.of();

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/sign/reports/empty.csv"))
                .willReturn(aResponse().withStatus(200).withBody(""))
        );

        var emptyBodyTask = StorageCreateSignedUrl.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("empty.csv"))
            .expiresIn(Property.ofValue(60))
            .build();

        var emptyEx = assertThrows(IllegalStateException.class, () -> emptyBodyTask.run(runContext));
        assertThat(emptyEx.getMessage(), containsString("Empty response"));

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/sign/reports/no-field.csv"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"missing\"}")
                )
        );

        var missingFieldTask = StorageCreateSignedUrl.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("no-field.csv"))
            .expiresIn(Property.ofValue(60))
            .build();

        var missingEx = assertThrows(IllegalStateException.class, () -> missingFieldTask.run(runContext));
        assertThat(missingEx.getMessage(), containsString("signedURL"));
    }

    @Test
    void listBuckets_returnsBucketMetadata() throws Exception {
        var runContext = runContextFactory.of();

        wireMock.stubFor(
            get(urlEqualTo("/storage/v1/bucket"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("[{\"id\":\"reports\",\"name\":\"reports\",\"public\":false},{\"id\":\"avatars\",\"name\":\"avatars\",\"public\":true}]")
                )
        );

        var task = StorageListBuckets.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .build();

        var output = task.run(runContext);

        assertThat(output.getSize(), is(2));
        assertThat(output.getBuckets(), hasSize(2));
        assertThat(output.getBuckets().getFirst().get("id"), is("reports"));
        assertThat(output.getBuckets().get(1).get("public"), is(true));
    }

    @Test
    void upload_non2xxResponse_throwsHttpClientResponseExceptionWithStatusAndBody() throws Exception {
        var runContext = runContextFactory.of();
        var sourceUri = runContext.storage().putFile(
            new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)),
            "fail.txt"
        );

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/reports/conflict.txt"))
                .willReturn(
                    aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"statusCode\":\"409\",\"error\":\"Duplicate\",\"message\":\"The resource already exists\"}")
                )
        );

        var conflictTask = StorageUpload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .destination(Property.ofValue("conflict.txt"))
            .from(Property.ofValue(sourceUri.toString()))
            .build();

        var conflictEx = assertThrows(HttpClientResponseException.class, () -> conflictTask.run(runContext));
        assertThat(conflictEx.getResponse().getStatus().getCode(), is(409));
        assertThat(conflictEx.getMessage(), containsString("The resource already exists"));

        wireMock.stubFor(
            post(urlEqualTo("/storage/v1/object/reports/auth-fail.txt"))
                .willReturn(
                    aResponse()
                        .withStatus(401)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"message\":\"Invalid API key\"}")
                )
        );

        var unauthorizedTask = StorageUpload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("wrong-key"))
            .bucket(Property.ofValue("reports"))
            .destination(Property.ofValue("auth-fail.txt"))
            .from(Property.ofValue(sourceUri.toString()))
            .build();

        var unauthorizedEx = assertThrows(HttpClientResponseException.class, () -> unauthorizedTask.run(runContext));
        assertThat(unauthorizedEx.getResponse().getStatus().getCode(), is(401));
        assertThat(unauthorizedEx.getMessage(), containsString("Invalid API key"));
    }

    @Test
    void download_nonAsciiAndSpaceFileName_sanitizesLocalFileName() throws Exception {
        var runContext = runContextFactory.of();
        var payloadBytes = "id,name\n1,ada\n2,bob\n".getBytes(StandardCharsets.UTF_8);

        wireMock.stubFor(
            get(urlEqualTo("/storage/v1/object/reports/daily/%C3%A9t%C3%A9%20report%201.csv"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withBody(payloadBytes)
                )
        );

        var task = StorageDownload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("daily/été report 1.csv"))
            .build();

        var output = task.run(runContext);
        assertThat(output.getUri(), is(notNullValue()));
        assertThat(output.getSize(), is((long) payloadBytes.length));
        try (var stream = runContext.storage().getFile(output.getUri())) {
            assertThat(stream.readAllBytes(), is(payloadBytes));
        }
    }

    @Test
    void createSignedUrl_nonPositiveExpiresIn_throwsIllegalArgumentException() {
        var runContext = runContextFactory.of();

        var task = StorageCreateSignedUrl.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("reports"))
            .path(Property.ofValue("daily/summary.csv"))
            .expiresIn(Property.ofValue(0))
            .build();

        var ex = assertThrows(IllegalArgumentException.class, () -> task.run(runContext));
        assertThat(ex.getMessage(), containsString("expiresIn"));
    }

    @Test
    void storageFlows_passYamlParseAndModelValidation() {
        var flows = List.of(
            """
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
                """,
            """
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
        );

        for (var yaml : flows) {
            var flow = YamlParser.parse(yaml, Flow.class);
            modelValidator.validate(flow);
        }
    }

    @Test
    void download_non2xxResponse_throwsHttpClientResponseException() {
        var runContext = runContextFactory.of();

        wireMock.stubFor(
            get(urlEqualTo("/storage/v1/object/missing-bucket/missing.txt"))
                .willReturn(
                    aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"statusCode\":\"404\",\"error\":\"Object not found\"}")
                )
        );

        var task = StorageDownload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofValue("missing-bucket"))
            .path(Property.ofValue("missing.txt"))
            .build();

        assertThrows(HttpClientResponseException.class, () -> task.run(runContext));
    }

    @Test
    void templatedBucketAndPath_rendersVariables() throws Exception {
        var runContext = runContextFactory.of(
            Map.of("vars", Map.of("bucket", "reports", "path", "2026/monthly.csv"))
        );
        var content = "col1,col2\na,b\n".getBytes(StandardCharsets.UTF_8);

        wireMock.stubFor(
            get(urlEqualTo("/storage/v1/object/reports/2026/monthly.csv"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/csv")
                        .withBody(content)
                )
        );

        var task = StorageDownload.builder()
            .url(Property.ofValue(baseUrl))
            .apiKey(Property.ofValue("test-service-role-key"))
            .bucket(Property.ofExpression("{{ vars.bucket }}"))
            .path(Property.ofExpression("{{ vars.path }}"))
            .build();

        var output = task.run(runContext);
        assertThat(output.getSize(), is((long) content.length));
    }
}
