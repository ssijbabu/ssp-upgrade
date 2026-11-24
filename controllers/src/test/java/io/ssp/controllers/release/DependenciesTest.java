package io.ssp.controllers.release;

import static org.assertj.core.api.Assertions.assertThat;

import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ComponentReleaseSpec;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.api.v1alpha1.ReleaseBindingStatus;
import io.ssp.api.v1alpha1.WorkloadSpec;
import java.util.List;
import org.junit.jupiter.api.Test;

class DependenciesTest {

  static Dependencies.Target target(List<String> allowedCallers, String... visibilityUrls) {
    ComponentRelease r = new ComponentRelease();
    r.setSpec(new ComponentReleaseSpec());
    r.getSpec().workload = new WorkloadSpec();
    WorkloadSpec.Endpoint ep = new WorkloadSpec.Endpoint();
    ep.type = "HTTP";
    ep.port = 8080;
    ep.allowedCallers = allowedCallers;
    r.getSpec().workload.endpoints.put("api", ep);
    ReleaseBinding b = new ReleaseBinding();
    b.setStatus(new ReleaseBindingStatus());
    for (int i = 0; i < visibilityUrls.length; i += 2) {
      b.getStatus()
          .endpoints
          .add(
              new ReleaseBindingStatus.EndpointAddress(
                  "api", visibilityUrls[i], "HTTP", visibilityUrls[i + 1]));
    }
    return new Dependencies.Target(b, r);
  }

  static WorkloadSpec.Dependency dep(String application, String component) {
    WorkloadSpec.Dependency d = new WorkloadSpec.Dependency();
    d.application = application;
    d.component = component;
    d.endpoint = "api";
    return d;
  }

  @Test
  void aComponentOfTheSameApplicationGetsTheProjectAddress() {
    var t =
        target(
            List.of(),
            "project",
            "http://orders.shop.svc:8080/",
            "external",
            "https://shop-orders.dv/");
    var c = Dependencies.resolve("shop", List.of(dep(null, "orders")), (a, comp) -> t).getFirst();
    assertThat(c.state).isEqualTo("Resolved");
    assertThat(c.url).isEqualTo("http://orders.shop.svc:8080/");
    assertThat(c.envName).isEqualTo("ORDERS_API_URL");
  }

  @Test
  void anotherApplicationNeedsToBeAllowedAndNeverGetsTheProjectAddress() {
    var refused = target(List.of(), "internal", "http://pay-api.dv.internal/");
    assertThat(
            Dependencies.resolve("shop", List.of(dep("pay", "api")), (a, comp) -> refused)
                .getFirst())
        .satisfies(c -> {
          assertThat(c.state).isEqualTo("Refused");
          assertThat(c.message).contains("does not allow callers from application shop");
        });
    var allowed =
        target(
            List.of("shop"),
            "project",
            "http://api.pay.svc/",
            "internal",
            "http://pay-api.dv.internal/");
    assertThat(
            Dependencies.resolve("shop", List.of(dep("pay", "api")), (a, comp) -> allowed)
                .getFirst()
                .url)
        .isEqualTo("http://pay-api.dv.internal/");
    var projectOnly = target(List.of("shop"), "project", "http://api.pay.svc/");
    assertThat(
            Dependencies.resolve("shop", List.of(dep("pay", "api")), (a, comp) -> projectOnly)
                .getFirst()
                .state)
        .isEqualTo("Refused");
  }

  @Test
  void aTargetThatDoesNotRunYetIsPending() {
    var c =
        Dependencies.resolve("shop", List.of(dep(null, "orders")), (a, comp) -> null).getFirst();
    assertThat(c.state).isEqualTo("Pending");
  }

  @Test
  void resolvedAddressesBecomeEnvironmentVariables() {
    ComponentRelease r = new ComponentRelease();
    r.setSpec(new ComponentReleaseSpec());
    r.getSpec().workload = new WorkloadSpec();
    r.getSpec().workload.container = new WorkloadSpec.Container();
    r.getSpec().workload.container.env.add(new WorkloadSpec.EnvVar("ORDERS_API_URL", "stale"));
    ReleaseBindingStatus.Connection c = new ReleaseBindingStatus.Connection();
    c.state = "Resolved";
    c.envName = "ORDERS_API_URL";
    c.url = "http://orders";
    ComponentRelease out = ReleaseBindingReconciler.withConnections(r, List.of(c));
    assertThat(out.getSpec().workload.container.env)
        .extracting(e -> e.name + "=" + e.value)
        .containsExactly("ORDERS_API_URL=http://orders");
    assertThat(r.getSpec().workload.container.env.getFirst().value)
        .as("original unchanged")
        .isEqualTo("stale");
  }
}
