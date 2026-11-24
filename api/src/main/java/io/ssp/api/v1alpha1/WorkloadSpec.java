package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Max;
import io.fabric8.generator.annotation.Min;
import io.fabric8.generator.annotation.Pattern;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.Size;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class WorkloadSpec {

  @Required
  @JsonPropertyDescription("The Component this workload belongs to.")
  public String component;

  @Required public Container container;

  @Size(max = 16)
  @JsonPropertyDescription("Endpoints by name.")
  public Map<String, Endpoint> endpoints = new LinkedHashMap<>();

  @Size(max = 32)
  @JsonPropertyDescription("Endpoints of other components this workload calls (plan week 19).")
  public List<Dependency> dependencies = new ArrayList<>();

  @Size(max = 20)
  @JsonPropertyDescription(
      "Resources the workload uses (plan week 20): its binding waits until each is ready in the"
          + " environment, and the outputs arrive as environment variables <envPrefix><OUTPUT>.")
  public List<Use> uses = new ArrayList<>();

  /** A Resource the workload uses. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Use {
    @Required
    @JsonPropertyDescription("The Resource: its name, or <name>-<environment> per environment.")
    public String resource;

    @JsonPropertyDescription(
        "Prefix of the variables, for example DB_ (default: the name in capitals and _).")
    public String envPrefix;
  }

  /** The main container. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Container {
    @JsonPropertyDescription(
        "Image, preferably by digest. Leave it out for a component with spec.build: the build"
            + " writes it.")
    public String image;

    public List<String> command;
    public List<String> args;

    @Size(max = 128)
    public List<EnvVar> env = new ArrayList<>();

    @Size(max = 32)
    public List<File> files = new ArrayList<>();
  }

  /** An environment variable with a literal value. Secrets come in plan week 11. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class EnvVar {
    @Required
    @Pattern("^[A-Za-z_][A-Za-z0-9_]*$")
    public String name;

    public String value;

    public EnvVar() {}

    public EnvVar(String name, String value) {
      this.name = name;
      this.value = value;
    }
  }

  /** A file mounted into the container. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class File {
    @Required public String name;
    @Required public String mountPath;
    public String value;
  }

  /** A port the workload serves. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @ValidationRule(
      value =
          "!has(self.visibility) || self.visibility.all(v, v in ['project', 'namespace', 'internal', 'external'])",
      message = "visibility must be project, namespace, internal or external")
  public static class Endpoint {
    @Required
    @Pattern("^(HTTP|GRPC|GraphQL|Websocket|TCP|UDP)$")
    public String type;

    @Required
    @Min(1)
    @Max(65535)
    public Integer port;

    @Size(max = 4)
    public List<String> visibility = new ArrayList<>();

    public String basePath;

    @Size(max = 50)
    @JsonPropertyDescription(
        "Other applications whose components may call this endpoint (plan week 19). Components of"
            + " the same application always may; others are refused unless listed here.")
    public List<String> allowedCallers = new ArrayList<>();
  }

  /** An endpoint of another component. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Dependency {
    public String application;
    @Required public String component;
    @Required public String endpoint;

    @JsonPropertyDescription("Environment variable that receives the endpoint's address.")
    public String envName;
  }
}
