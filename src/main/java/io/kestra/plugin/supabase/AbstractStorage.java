package io.kestra.plugin.supabase;

import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

import io.kestra.core.exceptions.IllegalVariableEvaluationException;
import io.kestra.core.http.HttpRequest;
import io.kestra.core.runners.RunContext;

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
public abstract class AbstractStorage extends AbstractSupabaseConnection {

    protected static final String STORAGE_V1_PATH = "/storage/v1";

    protected String normalizeStorageBaseUrl(RunContext runContext) throws IllegalVariableEvaluationException {
        return normalizeBaseUrl(runContext, STORAGE_V1_PATH);
    }

    protected HttpRequest.HttpRequestBuilder baseRequest(RunContext runContext, String endpoint) throws IllegalVariableEvaluationException, URISyntaxException {
        return baseConnectionRequest(runContext, STORAGE_V1_PATH, endpoint);
    }

    protected String buildObjectEndpoint(String prefix, String bucket, String objectPath, String pathPropertyName) {
        validateBucket(bucket);
        var encodedBucket = encodePathSegment(bucket);
        var encodedPath = encodeObjectPath(objectPath, pathPropertyName);
        return prefix + "/" + encodedBucket + "/" + encodedPath;
    }

    static void validateBucket(String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("Invalid 'bucket' value: bucket must not be blank");
        }
        if (".".equals(bucket) || "..".equals(bucket) || bucket.contains("/") || bucket.contains("\\")) {
            throw new IllegalArgumentException("Invalid 'bucket' value: path separators and dot segments '.' or '..' are not allowed");
        }
    }

    static String encodeObjectPath(String path, String propertyName) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("Invalid '" + propertyName + "' value: path must not be blank");
        }
        if (path.contains("\\")) {
            throw new IllegalArgumentException("Invalid '" + propertyName + "' value: backslashes are not allowed");
        }
        var trimmed = path.replaceAll("^/+", "").replaceAll("/+$", "");
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Invalid '" + propertyName + "' value: path must not be empty");
        }
        var segments = Arrays.stream(trimmed.split("/"))
            .filter(segment -> !segment.isEmpty())
            .toList();
        for (var segment : segments) {
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Invalid '" + propertyName + "' value: dot segments '.' and '..' are not allowed");
            }
        }
        return segments.stream()
            .map(AbstractStorage::encodePathSegment)
            .collect(Collectors.joining("/"));
    }

    private static String encodePathSegment(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
