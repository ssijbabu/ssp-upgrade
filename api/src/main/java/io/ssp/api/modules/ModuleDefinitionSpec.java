package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.crd.generator.annotation.PreserveUnknownFields;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.List;

/**
 * The content of a module's {@code module.yaml} (ADR-011): its version, what it needs, and what it
 * brings to each plane. Paths are relative to the root of the module's OCI artifact.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class ModuleDefinitionSpec {
  public static final String SEMVER = "^[0-9]+\\.[0-9]+\\.[0-9]+(-[0-9A-Za-z.-]+)?$";

  @Required
  @Pattern(SEMVER)
  public String version;

  public String displayName;
  public String description;
  public String owner;

  @Pattern("^(experimental|beta|stable)$")
  public String maturity = "beta";

  @JsonPropertyDescription("Stacks the module may run on: np, pr, local.")
  public List<String> stacks = new ArrayList<>(List.of("np", "pr"));

  public Requires requires = new Requires();
  public List<String> conflicts = new ArrayList<>();
  public Config config = new Config();
  public Planes planes = new Planes();
  public Platform platform = new Platform();
  public Uninstall uninstall = new Uninstall();

  @JsonPropertyDescription("Oldest version this version can be rolled back to (a semver range).")
  public String rollbackTo;

  @JsonPropertyDescription("Rules outside the module's own API groups, each with its reason.")
  public List<Privileged> privileged = new ArrayList<>();

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Requires {
    @JsonPropertyDescription("Semver range of core, for example \">=1.2.0 <2.0.0\".")
    public String core;

    public List<Dependency> modules = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Dependency {
    @Required public String name;
    public String version;
    public boolean optional;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Config {
    @JsonPropertyDescription("Path of the JSON schema of the module's settings (Helm values).")
    public String schema;

    @PreserveUnknownFields public JsonNode defaults;
    public List<SecretRequest> secretRefs = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class SecretRequest {
    @Required public String name;
    public String description;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Planes {
    public Control control = new Control();
    public AddOns data = new AddOns();
    public AddOns build = new AddOns();
    public Observability observability = new Observability();
    public Experience experience = new Experience();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Control {
    @JsonPropertyDescription("Path of the Helm chart in the artifact.")
    public String chart;

    public List<String> crds = new ArrayList<>();
    public Api api;
    public Extensions extensions = new Extensions();
    public List<Gate> readinessGates = new ArrayList<>();
    public List<Hook> renderHooks = new ArrayList<>();
    public List<Notice> notices = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Api {
    @Required public String service;
    public int port = 8080;

    @JsonPropertyDescription("Versioned base path, for example /build/v1.")
    public String basePath;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Extensions {
    public List<Section> sections = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Section {
    @Required public String kind;
    @Required public String name;

    @JsonPropertyDescription("Path of the section's OpenAPI v3 schema (JSON or YAML).")
    public String schema;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Gate {
    @JsonPropertyDescription("Condition type, prefixed with the module's API group.")
    @Required
    public String condition;

    @JsonPropertyDescription(
        "CEL over binding, release and environment; the gate applies when it is true (default"
            + " always).")
    public String when;

    public Integer timeoutSeconds;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Hook {
    @Required public String name;

    @Pattern("^(Freeze|PreRender|PostRender)$")
    @Required
    public String phase;

    public String when;
    public String path;
    public List<String> kinds = new ArrayList<>();
    public Integer timeoutSeconds;

    @Pattern("^(Fail|Ignore)$")
    public String failurePolicy = "Fail";

    public Integer order;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Notice {
    public String group;
    public String version;
    @Required public String resource;
    public String fieldSelector;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class AddOns {
    public List<AddOn> addOns = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class AddOn {
    @Required public String name;

    @JsonPropertyDescription("Path of the AddOnTemplate (and ClusterManagementAddOn) YAML.")
    @Required
    public String template;

    @JsonPropertyDescription("Cluster types that get the add-on; every managed cluster when empty.")
    public List<String> clusterTypes = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Observability {
    public List<String> alertRules = new ArrayList<>();
    public List<String> dashboards = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Experience {
    public List<String> views = new ArrayList<>();
    public List<String> forms = new ArrayList<>();
    public String bundle;
    public String cli;
    public String docs;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Platform {
    @JsonPropertyDescription("Paths (globs) of platform kinds: traits, types, templates.")
    public List<String> kinds = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Uninstall {
    public List<Blocker> blockWhile = new ArrayList<>();

    @JsonPropertyDescription("CRDs kept (with their objects) when the module is removed.")
    public List<String> keep = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Blocker {
    public String group;
    public String version;
    @Required public String resource;

    @JsonPropertyDescription("Only objects whose status.phase is this (any when empty).")
    public String phase;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Privileged {
    @Required public String reason;
    public List<String> apiGroups = new ArrayList<>();
    public List<String> resources = new ArrayList<>();
    public List<String> verbs = new ArrayList<>();
  }
}
