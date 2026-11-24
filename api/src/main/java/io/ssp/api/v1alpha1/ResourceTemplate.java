package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;

/**
 * One Kubernetes object to render. String values may hold {@code ${...}} CEL expressions; see the
 * template engine (plan week 5).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResourceTemplate {

  @Pattern("^[a-z0-9]([-a-z0-9]*[a-z0-9])?$")
  @Size(max = 63)
  @JsonPropertyDescription(
      "Identifier of this template, unique within its type. Required on component and"
          + " application types; optional in a trait's creates.")
  public String id;

  @JsonPropertyDescription("CEL expression in ${...}; the object is rendered only when it is true.")
  public String includeWhen;

  @JsonPropertyDescription(
      "CEL expression in ${...} that yields a list or map; one object is rendered per item.")
  public String forEach;

  @Pattern("^[a-zA-Z_][a-zA-Z0-9_]*$")
  @JsonPropertyDescription("Name of the loop variable for forEach (default: item).")
  public String var;

  @Required
  @PreserveUnknownFields
  @JsonPropertyDescription("The Kubernetes object, with ${...} expressions.")
  public JsonNode template;
}
