package io.ssp.modules.networking;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** The networking module's sections on core kinds (ADR-013 contracts 1 and 4). */
public final class Sections {
  private Sections() {}

  public static final String MODULE = "networking";
  public static final String GROUP = "networking.ssp.io";

  /** {@code Workload.spec.extensions.networking}: the endpoints the workload calls. */
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Workload {
    public List<Dependency> dependencies = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Dependency {
    public String application;
    public String component;
    public String endpoint;
    public String envName;
  }

  /**
   * {@code ComponentRelease.spec.extensions.networking}: endpoint types frozen with the release.
   */
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Release {
    public List<Frozen> endpointTypes = new ArrayList<>();
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Frozen {
    public String name;
    public JsonNode spec;
  }

  /** {@code ReleaseBinding.status.extensions.networking}: addresses and connections. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Status {
    public List<Address> endpoints = new ArrayList<>();
    public List<Connection> connections = new ArrayList<>();
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Address {
    public String name;
    public String visibility;
    public String type;
    public String url;

    public Address() {}

    public Address(String name, String visibility, String type, String url) {
      this.name = name;
      this.visibility = visibility;
      this.type = type;
      this.url = url;
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Connection {
    public String application;
    public String component;
    public String endpoint;
    public String state;
    public String url;
    public String envName;
    public String message;
  }

  /** A gateway endpoints attach to (was EnvironmentSpec.Gateway). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  @JsonIgnoreProperties(ignoreUnknown = true)
  public static class Gateway {
    public String name;
    public String namespace;
    public String host;
  }
}
