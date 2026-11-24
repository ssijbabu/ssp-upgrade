package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.kubernetes.api.model.Condition;
import java.util.ArrayList;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class KubernetesClusterStatus {

  @JsonPropertyDescription(
      "Pending, Provisioning, Registering, Ready, Deleting or Failed. Registering means the nodes"
          + " are ready and the cluster is waiting to join OCM.")
  private Phase phase;

  private Long observedGeneration;

  @JsonPropertyDescription("Why the cluster is in its phase, in one sentence.")
  private String message;

  @JsonPropertyDescription("The Cluster API Cluster that SSP created.")
  private ObjectRef clusterRef;

  @JsonPropertyDescription("The Kubernetes version Cluster API reports for the control plane.")
  private String kubernetesVersion;

  private NodeCounts controlPlane;

  private NodeCounts workers;

  @JsonPropertyDescription(
      "InfrastructureReady, ControlPlaneReady, WorkersReady, Registered, AddOnsHealthy, Ready.")
  private List<Condition> conditions = new ArrayList<>();

  public Phase getPhase() {
    return phase;
  }

  public void setPhase(Phase phase) {
    this.phase = phase;
  }

  public Long getObservedGeneration() {
    return observedGeneration;
  }

  public void setObservedGeneration(Long observedGeneration) {
    this.observedGeneration = observedGeneration;
  }

  public String getMessage() {
    return message;
  }

  public void setMessage(String message) {
    this.message = message;
  }

  public ObjectRef getClusterRef() {
    return clusterRef;
  }

  public void setClusterRef(ObjectRef clusterRef) {
    this.clusterRef = clusterRef;
  }

  public String getKubernetesVersion() {
    return kubernetesVersion;
  }

  public void setKubernetesVersion(String kubernetesVersion) {
    this.kubernetesVersion = kubernetesVersion;
  }

  public NodeCounts getControlPlane() {
    return controlPlane;
  }

  public void setControlPlane(NodeCounts controlPlane) {
    this.controlPlane = controlPlane;
  }

  public NodeCounts getWorkers() {
    return workers;
  }

  public void setWorkers(NodeCounts workers) {
    this.workers = workers;
  }

  public List<Condition> getConditions() {
    return conditions;
  }

  public void setConditions(List<Condition> conditions) {
    this.conditions = conditions;
  }

  /** Desired and ready node counts. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class NodeCounts {
    private Integer desired;
    private Integer ready;

    public NodeCounts() {}

    public NodeCounts(Integer desired, Integer ready) {
      this.desired = desired;
      this.ready = ready;
    }

    public Integer getDesired() {
      return desired;
    }

    public void setDesired(Integer desired) {
      this.desired = desired;
    }

    public Integer getReady() {
      return ready;
    }

    public void setReady(Integer ready) {
      this.ready = ready;
    }
  }
}
