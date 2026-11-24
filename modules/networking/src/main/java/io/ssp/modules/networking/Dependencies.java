package io.ssp.modules.networking;

import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.WorkloadSpec;
import io.ssp.modules.networking.Sections.Connection;
import io.ssp.sdk.Extensions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Dependencies between components (plan week 19): a workload names the endpoints it calls; SSP
 * finds where each runs in the same environment and gives the caller its address in an environment
 * variable. A call to another application's endpoint is allowed only when that endpoint lists the
 * caller's application in {@code allowedCallers}.
 */
public final class Dependencies {

  /** A target component in one environment: its binding there and the release it runs. */
  public record Target(ReleaseBinding binding, ComponentRelease release) {}

  /** The address visibilities a caller uses, in order of preference. */
  static final List<String> SAME_APPLICATION =
      List.of("project", "namespace", "internal", "external");

  static final List<String> OTHER_APPLICATION = List.of("internal", "namespace", "external");

  private Dependencies() {}

  /**
   * One connection per dependency.
   *
   * @param lookup (application, component) to the component's target in the caller's environment,
   *     or null when it has no binding there
   */
  public static List<Connection> resolve(
      String application,
      List<Sections.Dependency> dependencies,
      BiFunction<String, String, Target> lookup) {
    List<Connection> out = new ArrayList<>();
    if (dependencies == null) {
      return out;
    }
    for (Sections.Dependency d : dependencies) {
      Connection c = new Connection();
      c.application =
          d.application == null || d.application.isBlank() ? application : d.application;
      c.component = d.component;
      c.endpoint = d.endpoint;
      c.envName = envName(d);
      boolean sameApplication = c.application.equals(application);
      Target t = lookup.apply(c.application, c.component);
      if (t == null || t.release() == null) {
        c.state = "Pending";
        c.message = c.application + "/" + c.component + " does not run in this environment yet";
        out.add(c);
        continue;
      }
      WorkloadSpec.Endpoint ep =
          t.release().getSpec().workload == null || t.release().getSpec().workload.endpoints == null
              ? null
              : t.release().getSpec().workload.endpoints.get(d.endpoint);
      if (ep == null) {
        c.state = "Refused";
        c.message = c.application + "/" + c.component + " has no endpoint " + d.endpoint;
        out.add(c);
        continue;
      }
      if (!sameApplication
          && (ep.allowedCallers == null || !ep.allowedCallers.contains(application))) {
        c.state = "Refused";
        c.message =
            "endpoint "
                + d.endpoint
                + " of "
                + c.application
                + "/"
                + c.component
                + " does not allow callers from application "
                + application
                + " (allowedCallers)";
        out.add(c);
        continue;
      }
      Optional<String> url =
          address(t.binding(), d.endpoint, sameApplication ? SAME_APPLICATION : OTHER_APPLICATION);
      if (url.isEmpty()) {
        c.state = sameApplication ? "Pending" : "Refused";
        c.message =
            sameApplication
                ? "endpoint " + d.endpoint + " has no address yet"
                : "endpoint "
                    + d.endpoint
                    + " is not visible outside its application (needs namespace, internal or external)";
      } else {
        c.state = "Resolved";
        c.url = url.get();
      }
      out.add(c);
    }
    return out;
  }

  /** The target binding's address for an endpoint, in the first visibility it has. */
  static Optional<String> address(ReleaseBinding target, String endpoint, List<String> preference) {
    Sections.Status st =
        target == null || target.getStatus() == null
            ? null
            : Extensions.get(target.getStatus().extensions, Sections.MODULE, Sections.Status.class);
    if (st == null || st.endpoints == null) {
      return Optional.empty();
    }
    for (String v : preference) {
      for (Sections.Address a : st.endpoints) {
        if (endpoint.equals(a.name) && v.equals(a.visibility)) {
          return Optional.ofNullable(a.url);
        }
      }
    }
    return Optional.empty();
  }

  /** The variable that receives the address: envName, or COMPONENT_ENDPOINT_URL. */
  static String envName(Sections.Dependency d) {
    if (d.envName != null && !d.envName.isBlank()) {
      return d.envName;
    }
    return (d.component + "_" + d.endpoint + "_URL")
        .toUpperCase(Locale.ROOT)
        .replaceAll("[^A-Z0-9_]", "_");
  }
}
