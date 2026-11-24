package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import io.fabric8.generator.annotation.Min;
import io.fabric8.generator.annotation.Required;

/** Node counts for one named size. */
@com.fasterxml.jackson.annotation.JsonInclude(
    com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
public class ClusterSize {

  @Required
  @Min(1)
  private int controlPlane = 1;

  @Required
  @Min(0)
  private int workers = 1;

  @com.fasterxml.jackson.annotation.JsonPropertyDescription(
      "Estimated cost per month of a cluster of this size, shown to teams, for example \"EUR 640\".")
  private String monthlyCost;

  public String getMonthlyCost() {
    return monthlyCost;
  }

  public void setMonthlyCost(String monthlyCost) {
    this.monthlyCost = monthlyCost;
  }

  public ClusterSize() {}

  public ClusterSize(int controlPlane, int workers) {
    this.controlPlane = controlPlane;
    this.workers = workers;
  }

  public int getControlPlane() {
    return controlPlane;
  }

  public void setControlPlane(int controlPlane) {
    this.controlPlane = controlPlane;
  }

  public int getWorkers() {
    return workers;
  }

  public void setWorkers(int workers) {
    this.workers = workers;
  }
}
