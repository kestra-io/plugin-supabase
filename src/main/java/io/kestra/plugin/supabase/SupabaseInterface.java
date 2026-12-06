package io.kestra.plugin.supabase;

import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Interface defining common properties for Supabase tasks.
 */
public interface SupabaseInterface {

    Property<String> getUrl();

    Property<String> getApiKey();

    @Schema(
        title = "Database schema",
        description = "Postgres schema for the request; defaults to `public` and adds Accept-Profile/Content-Profile headers when set."
    )
    @PluginProperty(group = "advanced")
    Property<String> getSchema();
}
