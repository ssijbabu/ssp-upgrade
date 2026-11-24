package io.ssp.api.v1alpha1;

/** Lifecycle phase of a {@link KubernetesCluster}. */
public enum Phase {
  /** Accepted; nothing created yet. */
  Pending,
  /** Cluster API is creating infrastructure and nodes. */
  Provisioning,
  /** Nodes are ready; the cluster is joining OCM (plan week 3). */
  Registering,
  /** Registered with OCM and the type's add-ons are healthy (plan week 3). */
  Ready,
  /** Being deleted. */
  Deleting,
  /** Cannot make progress without a change; see the message and conditions. */
  Failed
}
