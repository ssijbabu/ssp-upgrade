package io.ssp.modules.build.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Required;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class BuildTemplateSpec {

  @JsonPropertyDescription("Parameters a component's build may set (spec.build.parameters).")
  public SchemaSection parameters;

  @Required
  @PreserveUnknownFields
  @JsonPropertyDescription(
      "The Argo Workflow. Variables: build (repository, revision, path, image, cacheImage,"
          + " registry), metadata (name, namespace, applicationName, componentName), parameters."
          + " The workflow must output the pushed image's digest as the global parameter"
          + " \"digest\".")
  public JsonNode workflow;
}
