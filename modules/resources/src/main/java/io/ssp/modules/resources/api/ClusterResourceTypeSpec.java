package io.ssp.modules.resources.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ClusterResourceTypeSpec {

  @JsonPropertyDescription("Schema of the Resource's spec.parameters.")
  public SchemaSection parameters;

  @JsonPropertyDescription(
      "Objects to deliver. Variables: metadata (name, namespace, applicationName, environmentName,"
          + " labels) and parameters.")
  public List<ResourceTemplate> resources = new ArrayList<>();

  @JsonPropertyDescription(
      "When the resource is ready on a cluster: every rule holds for the delivered objects of its"
          + " kind (status feedback). No rules: ready once applied.")
  public List<ReadyWhen> readyWhen = new ArrayList<>();

  @JsonPropertyDescription(
      "What callers receive, as templates (same variables): for example host, port, database."
          + " Never a password: services use workload identity, or Key Vault through the CSI driver.")
  public Map<String, String> outputs = new LinkedHashMap<>();

  /** One readiness rule, read through OCM status feedback. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class ReadyWhen {
    @Required
    @JsonPropertyDescription("API group of the object, empty for the core group.")
    public String group;

    @Required
    @JsonPropertyDescription("Resource (plural), for example statefulsets.")
    public String resource;

    @Required
    @JsonPropertyDescription("Kind, for example StatefulSet.")
    public String kind;

    @Required
    @JsonPropertyDescription("JSONPath into the object, for example .status.readyReplicas.")
    public String jsonPath;

    @Required
    @JsonPropertyDescription("The value it must have, as text, for example 1 or True.")
    public String equals;
  }
}
