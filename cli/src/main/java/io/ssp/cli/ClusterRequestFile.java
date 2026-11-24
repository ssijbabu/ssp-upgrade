package io.ssp.cli;

import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.modules.clusters.api.KubernetesCluster;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The YAML file a cluster request is, and the checks the CLI can make before opening the PR. */
public final class ClusterRequestFile {

  private ClusterRequestFile() {}

  public static String render(
      String name,
      String type,
      String team,
      String environment,
      String stack,
      String size,
      String version) {
    return """
    apiVersion: ssp.io/v1alpha1
    kind: KubernetesCluster
    metadata:
      name: %s
    spec:
      type: %s
      team: %s
      environment: %s
      stack: %s
      size: %s
      version: %s
    """
        .formatted(name, type, team, environment, stack, size, version);
  }

  /** Checks the hub's admission webhook will also make; failing early saves a pull request. */
  public static List<String> checkAgainstType(
      ClusterType type, String environment, String stack, String size, String version) {
    List<String> problems = new ArrayList<>();
    var t = type.getSpec();
    String typeName = type.getMetadata().getName();
    if (!t.getEnvironments().contains(environment)) {
      problems.add(
          "type "
              + typeName
              + " does not allow environment "
              + environment
              + " (allowed: "
              + String.join(", ", t.getEnvironments())
              + ")");
    }
    if (!t.getStacks().contains(stack)) {
      problems.add("type " + typeName + " does not allow stack " + stack);
    }
    if (!t.getSizes().containsKey(size)) {
      problems.add(
          "type "
              + typeName
              + " has no size "
              + size
              + " (sizes: "
              + String.join(", ", t.getSizes().keySet())
              + ")");
    }
    if (version != null && !t.getKubernetesVersions().contains(version)) {
      problems.add(
          "type "
              + typeName
              + " does not allow version "
              + version
              + " (allowed: "
              + String.join(", ", t.getKubernetesVersions())
              + ")");
    }
    return problems;
  }

  public static String newestVersion(ClusterType type) {
    return type.getSpec().getKubernetesVersions().stream()
        .max(Comparator.comparing(ClusterRequestFile::versionKey))
        .orElse(null);
  }

  private static String versionKey(String v) {
    String[] p = (v.startsWith("v") ? v.substring(1) : v).split("[.-]");
    StringBuilder key = new StringBuilder();
    for (int i = 0; i < 3; i++) {
      key.append(
          String.format("%06d", i < p.length && p[i].matches("\\d+") ? Integer.parseInt(p[i]) : 0));
    }
    return key.toString();
  }

  /**
   * Changes size or version in an existing request file, keeping everything else. Null means
   * unchanged.
   */
  public static String change(String existingYaml, String size, String version) {
    if (existingYaml == null) {
      throw new IllegalArgumentException(
          "the cluster request file does not exist in the repository");
    }
    KubernetesCluster kc =
        io.fabric8.kubernetes.client.utils.Serialization.unmarshal(
            existingYaml, KubernetesCluster.class);
    var spec = kc.getSpec();
    return render(
        kc.getMetadata().getName(),
        spec.getType(),
        spec.getTeam(),
        spec.getEnvironment(),
        spec.getStack(),
        size != null ? size : spec.getSize(),
        version != null ? version : spec.getVersion());
  }
}
