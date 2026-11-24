package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Where a cluster runs. */
public enum Provider {
  /** Cluster API Docker provider: clusters as containers on a laptop or CI runner. */
  @JsonProperty("local")
  LOCAL,

  /** AKS through Cluster API Provider Azure (CAPZ), managed control plane (plan week 13). */
  @JsonProperty("aks")
  AKS,

  /** VKS: clusters created on a vSphere Supervisor, imported into OCM (plan week 13). */
  @JsonProperty("vks")
  VKS;

  public String value() {
    return name().toLowerCase(java.util.Locale.ROOT);
  }
}
