package io.ssp.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.ssp.api.v1alpha1.ApplicationTypeSpec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders an application's namespace on one cluster (the platform-owned {@code ns-<application>}
 * work): the {@code Namespace} with Pod Security labels and the executor {@code ServiceAccount}
 * {@code ssp-app-<application>}, which SSP always adds, then the {@link ApplicationTypeSpec}'s
 * resources (Role, quota, limits, network policies...).
 *
 * <p>Template variables: {@code metadata} (name, namespace, applicationName, team, environmentName,
 * clusterName, labels, executor) and {@code environmentConfigs}.
 */
public final class ApplicationRenderer {

  /**
   * Platform labels on every application namespace. Pod Security: enforce baseline, warn and audit
   * restricted. Image signatures: the clusters' policy-controller checks pods here (plan week 11).
   */
  public static final Map<String, String> NAMESPACE_LABELS =
      Map.of(
          "pod-security.kubernetes.io/enforce", "baseline",
          "pod-security.kubernetes.io/warn", "restricted",
          "pod-security.kubernetes.io/audit", "restricted",
          "policy.sigstore.dev/include", "true");

  public record Input(
      String application,
      String team,
      String environment,
      String cluster,
      String typeName,
      ApplicationTypeSpec type,
      JsonNode environmentConfigs) {}

  private final TemplateEngine engine;

  public ApplicationRenderer(TemplateEngine engine) {
    this.engine = engine;
  }

  public ApplicationRenderer() {
    this(new TemplateEngine());
  }

  /** The executor ServiceAccount's name for an application. */
  public static String executor(String application) {
    return "ssp-app-" + application;
  }

  public List<ObjectNode> render(Input in, Budget budget) {
    String label = "application type " + in.typeName();
    ObjectNode labels = Values.JSON.objectNode();
    labels.put("ssp.io/application", in.application());
    labels.put("ssp.io/team", in.team());
    labels.put("app.kubernetes.io/managed-by", "ssp");

    ObjectNode metadata = Values.JSON.objectNode();
    metadata.put("name", in.application());
    metadata.put("namespace", in.application());
    metadata.put("applicationName", in.application());
    metadata.put("team", in.team());
    metadata.put("environmentName", in.environment());
    metadata.put("clusterName", in.cluster());
    metadata.put("executor", executor(in.application()));
    metadata.set("labels", labels);

    JsonNode schema =
        in.type().environmentConfigs == null ? null : in.type().environmentConfigs.openAPIV3Schema;
    JsonNode env = Schemas.withDefaults(schema, in.environmentConfigs());
    List<String> errors = Schemas.validate(schema, env);
    if (!errors.isEmpty()) {
      throw new TemplateException(label + " environmentConfigs: " + String.join("; ", errors));
    }
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", metadata);
    vars.put("environmentConfigs", env);

    List<ObjectNode> out = new ArrayList<>();
    ObjectNode ns = Values.JSON.objectNode();
    ns.put("apiVersion", "v1");
    ns.put("kind", "Namespace");
    ObjectNode nsMeta = ns.putObject("metadata");
    nsMeta.put("name", in.application());
    ObjectNode nsLabels = labels.deepCopy();
    NAMESPACE_LABELS.forEach(nsLabels::put);
    nsMeta.set("labels", nsLabels);
    out.add(ns);

    ObjectNode sa = Values.JSON.objectNode();
    sa.put("apiVersion", "v1");
    sa.put("kind", "ServiceAccount");
    ObjectNode saMeta = sa.putObject("metadata");
    saMeta.put("name", executor(in.application()));
    saMeta.put("namespace", in.application());
    saMeta.set("labels", labels.deepCopy());
    sa.put("automountServiceAccountToken", false);
    out.add(sa);

    for (ObjectNode o :
        new ResourceRenderer(engine).render(in.type().resources, vars, budget, label)) {
      String objNs = o.path("metadata").path("namespace").asText("");
      if (!objNs.equals(in.application())) {
        throw new TemplateException(
            label
                + ": "
                + o.path("kind").asText()
                + " "
                + o.path("metadata").path("name").asText()
                + " must be in namespace "
                + in.application()
                + ", not \""
                + objNs
                + "\"");
      }
      out.add(o);
    }
    return out;
  }
}
