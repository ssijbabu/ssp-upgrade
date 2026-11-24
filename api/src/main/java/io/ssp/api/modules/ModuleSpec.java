package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import java.util.LinkedHashMap;
import java.util.Map;

/** A module to enable (or disable), at an exact version, with its settings (ADR-012). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ModuleSpec {
  @Required public Source source;

  @JsonPropertyDescription("false removes the module, after checking that nothing uses it.")
  public boolean enabled = true;

  @PreserveUnknownFields
  @JsonPropertyDescription("Settings, validated against the module's config schema.")
  public JsonNode config;

  @JsonPropertyDescription("Secrets the module asked for, by the name it asked with.")
  public Map<String, SecretRef> secretRefs = new LinkedHashMap<>();

  public Upgrade upgrade = new Upgrade();

  @JsonPropertyDescription(
      "Cut-over: take over objects that exist already (Helm adoption) instead of creating them.")
  public boolean adopt;

  @JsonPropertyDescription("On removal, leave every object in place (a way back during cut-over).")
  public boolean orphan;

  @JsonPropertyDescription("Allow the module's coded portal bundle (ADR-014).")
  public boolean allowCode;

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Source {
    @Required
    @Pattern("^oci://.+")
    @JsonPropertyDescription(
        "OCI repository without tag, for example oci://registry/ssp-modules/build.")
    public String oci;

    @Required
    @Pattern(ModuleDefinitionSpec.SEMVER)
    public String version;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class SecretRef {
    @Required public String name;
    @Required public String namespace;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Upgrade {
    @Pattern("^(Automatic|Manual)$")
    public String strategy = "Automatic";
  }
}
