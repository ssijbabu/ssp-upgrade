package io.ssp.modules.build.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Required;

/**
 * The build module's section of a Component ({@code spec.extensions.build}, ADR-013): how the
 * component is built from source. It was {@code Component.spec.build} before v1beta2.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class BuildSpec {
  public static final String SECTION = "build";

  @Required public String template;

  @JsonPropertyDescription(
      "Git URL the build cluster can read; the application's repository when omitted.")
  public String repository;

  @JsonPropertyDescription("Folder of the source in the repository (the build context).")
  public String path;

  @JsonPropertyDescription("Branch to build on every push (default main).")
  public String branch;

  @PreserveUnknownFields
  @JsonPropertyDescription("Values for the template's parameter schema.")
  public JsonNode parameters;
}
