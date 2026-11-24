package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;

/** A parameter schema, written as an OpenAPI v3 schema (as in OpenChoreo). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SchemaSection {

  @PreserveUnknownFields
  @JsonPropertyDescription("OpenAPI v3 schema of the parameters, with defaults.")
  public JsonNode openAPIV3Schema;

  public SchemaSection() {}

  public SchemaSection(JsonNode openAPIV3Schema) {
    this.openAPIV3Schema = openAPIV3Schema;
  }
}
