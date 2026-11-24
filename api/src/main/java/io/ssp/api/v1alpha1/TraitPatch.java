package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import java.util.List;

/** JSON-patch operations a trait applies to objects its component type rendered. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TraitPatch {

  @Required public Target target;

  @Required
  @Size(min = 1)
  public List<Operation> operations;

  /** Which rendered objects to patch. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Target {
    @JsonPropertyDescription("API group; empty for the core group.")
    public String group;

    @Required public String version;

    @Required public String kind;

    @JsonPropertyDescription("CEL expression in ${...}; only patch when it is true.")
    public String where;
  }

  /** One RFC 6902 operation; path and value may hold ${...} expressions. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Operation {
    @Required
    @Pattern("^(add|remove|replace)$")
    public String op;

    @Required public String path;

    @PreserveUnknownFields public JsonNode value;
  }
}
