package io.ssp.modules.networking.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value =
        "!has(self.visibilities) || self.visibilities.all(v, v in ['project', 'namespace', 'internal', 'external'])",
    message = "visibilities are project, namespace, internal and external")
public class ClusterEndpointTypeSpec {

  @JsonPropertyDescription("Objects to render per visibility.")
  public Map<String, Visibility> visibilities = new LinkedHashMap<>();

  /** The objects for one visibility. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Visibility {
    @JsonPropertyDescription("Routes, network policies and the like, rendered per endpoint.")
    public List<ResourceTemplate> resources = new ArrayList<>();

    @JsonPropertyDescription(
        "The endpoint's address with this visibility, a template; for example"
            + " http://${metadata.name}.${metadata.namespace}.svc:${endpoint.port}.")
    public String url;
  }
}
