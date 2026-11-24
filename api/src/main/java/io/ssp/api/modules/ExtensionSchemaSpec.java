package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.List;

/** One module section on one core kind, with its schema per version. Named {kind}.{section}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ExtensionSchemaSpec {
  @Required public String module;

  @Required public String kind;

  @Required public String section;

  public List<Version> versions = new ArrayList<>();

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Version {
    @Required public String name;
    public boolean served = true;
    public boolean storage = true;
    @PreserveUnknownFields public JsonNode openAPIV3Schema;
  }

  /** The schema of the storage version, or null. */
  public JsonNode storageSchema() {
    return versions.stream()
        .filter(v -> v.storage)
        .findFirst()
        .map(v -> v.openAPIV3Schema)
        .orElse(null);
  }
}
