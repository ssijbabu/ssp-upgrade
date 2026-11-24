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

  @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "What modules report about this object, one section per module (ADR-013).")
  @io.fabric8.crd.generator.annotation.PreserveUnknownFields
  public java.util.Map<String, com.fasterxml.jackson.databind.JsonNode> extensions =
      new java.util.LinkedHashMap<>();
}
