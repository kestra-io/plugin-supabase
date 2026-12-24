package io.kestra.plugin.supabase;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.FileSerde;

import jakarta.inject.Inject;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@KestraTest
class InsertRenderTest {
    private static final String EXPRESSION = "{{ 7 * 7 }}";

    @Inject
    private RunContextFactory runContextFactory;

    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("localhost"), 0), 0);
        server.createContext("/", exchange ->
        {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var response = "[]".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void recordsReadFromFileAreSentAsText() throws Exception {
        var runContext = runContextFactory.of();

        var file = runContext.workingDir().createTempFile(".ion").toFile();
        try (OutputStream output = new FileOutputStream(file)) {
            FileSerde.write(output, row(EXPRESSION));
        }
        var uri = runContext.storage().putFile(file);
        Files.deleteIfExists(file.toPath());

        assertRequestBody(runContext, uri.toString(), "[{\"name\":\"{{ 7 * 7 }}\",\"kind\":\"row\"}]");
    }

    @Test
    void inlineMapIsRenderedOnce() throws Exception {
        assertRequestBody(contextWithValue(), row("{{ vars.value }}"), "[{\"name\":\"{{ 7 * 7 }}\",\"kind\":\"row\"}]");
    }

    @Test
    void inlineListOfMapsIsRenderedOnce() throws Exception {
        assertRequestBody(
            contextWithValue(),
            List.of(row("{{ vars.value }}"), row("{{ 1 + 1 }}")),
            "[{\"name\":\"{{ 7 * 7 }}\",\"kind\":\"row\"},{\"name\":\"2\",\"kind\":\"row\"}]"
        );
    }

    private RunContext contextWithValue() {
        return runContextFactory.of(Map.of("vars", Map.of("value", EXPRESSION)));
    }

    private static Map<String, Object> row(String name) {
        var row = new LinkedHashMap<String, Object>();
        row.put("name", name);
        row.put("kind", "row");
        return row;
    }

    private void assertRequestBody(RunContext runContext, Object data, String expected) throws Exception {
        var task = Insert.builder()
            .url(Property.ofValue("http://localhost:" + server.getAddress().getPort()))
            .apiKey(Property.ofValue("test-key"))
            .table(Property.ofValue("kestra"))
            .data(data)
            .build();

        task.run(runContext);

        assertThat(requestBody.get(), is(expected));
    }
}
