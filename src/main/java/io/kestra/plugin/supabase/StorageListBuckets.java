package io.kestra.plugin.supabase;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.JacksonMapper;

import io.swagger.v3.oas.annotations.media.Schema;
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
    title = "List Supabase Storage buckets",
    description = """
        Lists all accessible storage buckets via GET /storage/v1/bucket."""
)
@Plugin(
    examples = {
        @Example(
            title = "List all storage buckets in a Supabase project",
            full = true,
            code = """
                id: supabase_storage_list_buckets
                namespace: company.team

                tasks:
                  - id: list_buckets
                    type: io.kestra.plugin.supabase.StorageListBuckets
                    url: https://your-project.supabase.com
                    apiKey: "{{ secret('SUPABASE_API_KEY') }}"
                """
        )
    }
)
public class StorageListBuckets extends AbstractStorage implements RunnableTask<StorageListBuckets.Output> {

    @Override
    public Output run(RunContext runContext) throws Exception {
        try (var client = this.client(runContext)) {
            var request = baseRequest(runContext, "/bucket")
                .method("GET")
                .addHeader("Accept", "application/json")
                .build();

            var response = client.request(request, String.class);
            var responseBody = response.getBody();
            var buckets = responseBody != null && !responseBody.isBlank()
                ? JacksonMapper.ofJson().readValue(responseBody, new TypeReference<List<Map<String, Object>>>() {
                })
                : List.<Map<String, Object>> of();

            return Output.builder()
                .buckets(buckets)
                .size(buckets.size())
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "List of storage buckets",
            description = """
                List of bucket metadata maps returned by Supabase Storage."""
        )
        private final List<Map<String, Object>> buckets;

        @Schema(
            title = "Number of buckets returned",
            description = """
                Total count of buckets in the response."""
        )
        private final Integer size;
    }
}
