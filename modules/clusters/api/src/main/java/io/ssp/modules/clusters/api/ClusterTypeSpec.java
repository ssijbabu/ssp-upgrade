package io.ssp.modules.clusters.api;

import io.ssp.api.v1alpha1.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;
import io.fabric8.generator.annotation.ValidationRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@ValidationRule(
    value = "size(self.kubernetesVersions) > 0",
    message = "at least one Kubernetes version is required")
@ValidationRule(value = "size(self.sizes) > 0", message = "at least one size is required")
public class ClusterTypeSpec {

  @Required
  @JsonPropertyDescription(
      "Where clusters of this type run: local (Cluster API Docker provider), aks or vks.")
  private Provider provider;

  @Required
  @JsonPropertyDescription("The Cluster API ClusterClass that clusters of this type use.")
  private ObjectRef clusterClass;

  @Required
  @JsonPropertyDescription("Kubernetes versions teams may request, for example v1.36.1.")
  private List<String> kubernetesVersions = new ArrayList<>();

  @Required
  @JsonPropertyDescription("Named sizes, for example small and medium.")
  private Map<String, ClusterSize> sizes = new LinkedHashMap<>();

  @Required
  @JsonPropertyDescription("Environments this type may be used for, for example dv and te.")
  private List<String> environments = new ArrayList<>();

  @JsonPropertyDescription("Stacks this type may be used in: np, pr or both. Defaults to np.")
  private List<String> stacks = new ArrayList<>(List.of("np"));

  @JsonPropertyDescription("Add-ons every cluster of this type must have before it is Ready.")
  private List<String> addOns = new ArrayList<>();

  @JsonPropertyDescription(
      "ConfigMaps in the ClusterClass namespace applied once to each new cluster, through a"
          + " Cluster API ClusterResourceSet. Used for the CNI on local clusters.")
  private List<String> clusterResources = new ArrayList<>();

  @JsonPropertyDescription("Values for the ClusterClass variables.")
  private List<ClusterVariable> variables = new ArrayList<>();

  @JsonPropertyDescription("Pod and service networks for clusters of this type.")
  private ClusterNetwork network;

  @JsonPropertyDescription(
      "The ClusterClass machine deployment class used for workers. Defaults to default-worker.")
  private String workerClass = "default-worker";

  @JsonPropertyDescription("VKS only: where clusters of this type are created (plan week 13).")
  private Supervisor supervisor;

  public Supervisor getSupervisor() {
    return supervisor;
  }

  public void setSupervisor(Supervisor supervisor) {
    this.supervisor = supervisor;
  }

  /**
   * A vSphere Supervisor. SSP creates each cluster in the team's vSphere Namespace there, as a
   * ServiceAccount the platform team created in that namespace (its kubeconfig in a hub Secret).
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Supervisor {
    @io.fabric8.generator.annotation.Required
    @JsonPropertyDescription(
        "Secret in ssp-system with key 'kubeconfig' for the Supervisor API, as SSP's ServiceAccount.")
    public String kubeconfigSecret;

    @JsonPropertyDescription(
        "vSphere Namespace per cluster; {team} and {stack} are replaced (default {team}-{stack}).")
    public String namespaceTemplate;

    @JsonPropertyDescription("VM class for nodes, for example best-effort-medium.")
    public String vmClass;

    @JsonPropertyDescription("vSphere storage class for nodes and volumes.")
    public String storageClass;
  }

  public String getWorkerClass() {
    return workerClass;
  }

  public void setWorkerClass(String workerClass) {
    this.workerClass = workerClass;
  }

  public Provider getProvider() {
    return provider;
  }

  public void setProvider(Provider provider) {
    this.provider = provider;
  }

  public ObjectRef getClusterClass() {
    return clusterClass;
  }

  public void setClusterClass(ObjectRef clusterClass) {
    this.clusterClass = clusterClass;
  }

  public List<String> getKubernetesVersions() {
    return kubernetesVersions;
  }

  public void setKubernetesVersions(List<String> kubernetesVersions) {
    this.kubernetesVersions = kubernetesVersions;
  }

  public Map<String, ClusterSize> getSizes() {
    return sizes;
  }

  public void setSizes(Map<String, ClusterSize> sizes) {
    this.sizes = sizes;
  }

  public List<String> getEnvironments() {
    return environments;
  }

  public void setEnvironments(List<String> environments) {
    this.environments = environments;
  }

  public List<String> getStacks() {
    return stacks;
  }

  public void setStacks(List<String> stacks) {
    this.stacks = stacks;
  }

  public List<String> getAddOns() {
    return addOns;
  }

  public void setAddOns(List<String> addOns) {
    this.addOns = addOns;
  }

  public List<String> getClusterResources() {
    return clusterResources;
  }

  public void setClusterResources(List<String> clusterResources) {
    this.clusterResources = clusterResources;
  }

  public List<ClusterVariable> getVariables() {
    return variables;
  }

  public void setVariables(List<ClusterVariable> variables) {
    this.variables = variables;
  }

  public ClusterNetwork getNetwork() {
    return network;
  }

  public void setNetwork(ClusterNetwork network) {
    this.network = network;
  }
}
