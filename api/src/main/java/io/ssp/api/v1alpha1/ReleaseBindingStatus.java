package io.ssp.api.v1alpha1;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class ReleaseBindingStatus extends BasicStatus {

  /** The ComponentRelease this binding runs (the pinned one, or the component's latest). */
  public String release;

  /** The Placement and ManifestWorkReplicaSet in the application namespace. */
  public String placement;

  public String manifestWorkReplicaSet;

  /** The releases this binding has run, newest last (at most 20): promotions and rollbacks. */
  public List<HistoryEntry> history = new ArrayList<>();

  @JsonPropertyDescription(
      "A release the binding asks for but does not run yet (outside the change window, or waiting"
          + " for its rebuild).")
  public String pendingRelease;

  @JsonPropertyDescription("Production rebuild of the release (environments with spec.rebuild).")
  public Rebuild rebuild;

  /** The rebuild of a release in this stack and how it compares with the exported build. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Rebuild {
    public String buildRun;
    public String phase;

    @JsonPropertyDescription("The image this stack built and runs.")
    public String image;

    @JsonPropertyDescription("The image non-production built (from the export).")
    public String exportedImage;

    @JsonPropertyDescription("Whether both builds gave the same digest (reproducibility check).")
    public Boolean reproducible;
  }

  /** One release the binding started to run, and when. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class HistoryEntry {
    public String release;
    public String since;

    public HistoryEntry() {}

    public HistoryEntry(String release, String since) {
      this.release = release;
      this.since = since;
    }
  }

  /** Per cluster: applied, available, degraded. */
  public List<ClusterState> clusters = new ArrayList<>();

  /** The component's endpoints and their addresses, per visibility (plan week 17). */
  public List<EndpointAddress> endpoints = new ArrayList<>();

  /** The workload's dependencies and where they resolved (plan week 19). */
  public List<Connection> connections = new ArrayList<>();

  /** One dependency of the workload. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Connection {
    public String application;
    public String component;
    public String endpoint;

    @JsonPropertyDescription("Resolved, Pending (the target does not run here yet) or Refused.")
    public String state;

    public String url;
    public String envName;
    public String message;
  }

  /** One endpoint with one visibility, and where callers reach it. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class EndpointAddress {
    public String name;
    public String visibility;
    public String type;
    public String url;

    public EndpointAddress() {}

    public EndpointAddress(String name, String visibility, String type, String url) {
      this.name = name;
      this.visibility = visibility;
      this.type = type;
      this.url = url;
    }
  }

  /** Delivery state on one cluster. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class ClusterState {
    public String name;

    /** Available, Progressing, Degraded, NotApplied, or Unknown (cluster not reachable). */
    public String state;

    public Boolean applied;
    public Boolean available;
    public Boolean degraded;
    public String message;
  }
}
