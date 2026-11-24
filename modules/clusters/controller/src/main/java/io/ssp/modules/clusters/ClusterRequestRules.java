package io.ssp.modules.clusters;

import io.ssp.sdk.SemVer;

import io.ssp.modules.clusters.api.ClusterType;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.modules.clusters.api.KubernetesCluster;
import io.ssp.modules.clusters.api.KubernetesClusterSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The rules a cluster request must meet. Used by the admission webhook (to refuse a bad request)
 * and by the reconciler (to report a request that became invalid, for example after its type
 * changed).
 */
public final class ClusterRequestRules {

  private ClusterRequestRules() {}

  /**
   * @param type the requested ClusterType, or null if it does not exist
   * @param old the cluster before this change, or null on create
   * @return problems, empty if the request is valid
   */
  public static List<String> validate(
      KubernetesCluster cluster, ClusterType type, KubernetesCluster old) {
    List<String> problems = new ArrayList<>();
    KubernetesClusterSpec spec = cluster.getSpec();
    String name = cluster.getMetadata().getName();

    problems.addAll(nameProblems(name, spec));
    problems.addAll(planeProblems(spec));

    if (type == null) {
      problems.add("cluster type \"" + spec.getType() + "\" does not exist");
    } else {
      var t = type.getSpec();
      if (!t.getEnvironments().contains(spec.getEnvironment())) {
        problems.add(
            "type \""
                + spec.getType()
                + "\" does not allow environment \""
                + spec.getEnvironment()
                + "\" (allowed: "
                + String.join(", ", t.getEnvironments())
                + ")");
      }
      if (!t.getStacks().contains(spec.getStack())) {
        problems.add(
            "type \""
                + spec.getType()
                + "\" does not allow stack \""
                + spec.getStack()
                + "\" (allowed: "
                + String.join(", ", t.getStacks())
                + ")");
      }
      if (!t.getSizes().containsKey(spec.getSize())) {
        problems.add(
            "type \""
                + spec.getType()
                + "\" has no size \""
                + spec.getSize()
                + "\" (sizes: "
                + String.join(", ", t.getSizes().keySet())
                + ")");
      }
      boolean versionChanged =
          old == null || !Objects.equals(old.getSpec().getVersion(), spec.getVersion());
      if (versionChanged && !t.getKubernetesVersions().contains(spec.getVersion())) {
        problems.add(
            "type \""
                + spec.getType()
                + "\" does not allow version "
                + spec.getVersion()
                + " (allowed: "
                + String.join(", ", t.getKubernetesVersions())
                + ")");
      }
    }

    if (old != null) {
      var o = old.getSpec();
      for (String[] f :
          new String[][] {
            {"type", o.getType(), spec.getType()},
            {"team", o.getTeam(), spec.getTeam()},
            {"environment", o.getEnvironment(), spec.getEnvironment()},
            {"stack", o.getStack(), spec.getStack()}
          }) {
        if (!Objects.equals(f[1], f[2])) {
          problems.add(f[0] + " cannot change after creation (was \"" + f[1] + "\")");
        }
      }
      if (o.getVersion() != null
          && spec.getVersion() != null
          && SemVer.compare(spec.getVersion(), o.getVersion()) < 0) {
        problems.add("version cannot go down (was " + o.getVersion() + ")");
      }
    }
    return problems;
  }

  /**
   * Team clusters are named {@code <team>-<environment>}, optionally with a suffix; shared clusters
   * {@code shared-<environment>}; platform clusters start with the stack, for example {@code
   * np-build}.
   */
  /** Build and observability clusters are platform clusters (plan week 10). */
  static List<String> planeProblems(KubernetesClusterSpec spec) {
    if (!"application".equals(spec.getPlane()) && !Constants.PLATFORM_TEAM.equals(spec.getTeam())) {
      return List.of("plane " + spec.getPlane() + " is for platform clusters (team: platform)");
    }
    return List.of();
  }

  static List<String> nameProblems(String name, KubernetesClusterSpec spec) {
    if (name == null || spec.getTeam() == null || spec.getEnvironment() == null) {
      return List.of();
    }
    if (Constants.PLATFORM_TEAM.equals(spec.getTeam())) {
      String prefix = spec.getStack() + "-";
      return name.startsWith(prefix) && name.length() > prefix.length()
          ? List.of()
          : List.of(
              "platform cluster names must start with \""
                  + prefix
                  + "\", for example "
                  + prefix
                  + "build");
    }
    String base = spec.getTeam() + "-" + spec.getEnvironment();
    if (name.equals(base) || (name.startsWith(base + "-") && name.length() > base.length() + 1)) {
      return List.of();
    }
    return List.of("name must be \"" + base + "\" or start with \"" + base + "-\"");
  }
}
