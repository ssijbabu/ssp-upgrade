package io.ssp.modules.build;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildTemplateSpec;
import io.ssp.api.v1alpha1.ComponentSpec;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.template.Budget;
import io.ssp.template.Schemas;
import io.ssp.template.TemplateEngine;
import io.ssp.template.TemplateException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Renders a build into the ManifestWork for the build cluster (plan week 10). */
public final class Builds {

  public static final String NAMESPACE = "ssp-builds";
  public static final String EXECUTOR = "ssp-builder";
  public static final String RUNNER = "ssp-build-runner";
  public static final String LABEL_BUILD_RUN = Constants.LABEL_PREFIX + "build-run";

  private static final TemplateEngine ENGINE = new TemplateEngine();

  private Builds() {}

  /** Workflow and work name on the build cluster: unique across applications. */
  public static String name(String application, BuildRun run) {
    String n = "build-" + application + "-" + run.getMetadata().getName();
    return n.length() <= 63
        ? n
        : n.substring(0, 54) + "-" + Integer.toHexString(n.hashCode() & 0xfffffff);
  }

  /** Image name, without tag or digest. */
  public static String repositoryPath(String application, String component) {
    return application + "/" + component;
  }

  public record Input(
      String application,
      BuildRun run,
      ComponentSpec.Build build,
      String repositoryUrl,
      BuildTemplateSpec template,
      BuildSettings settings) {}

  /** The Workflow, rendered from the template. */
  public static JsonNode workflow(Input in) {
    JsonNodeFactory f = JsonNodeFactory.instance;
    String component = in.run().getSpec().component;
    String revision = in.run().getSpec().revision;
    ObjectNode build = f.objectNode();
    build.put("repository", in.settings().gitUrl(in.repositoryUrl()));
    build.put("revision", revision);
    build.put("path", in.build().path == null || in.build().path.isBlank() ? "." : in.build().path);
    build.put("registry", in.settings().pushRegistry());
    build.put(
        "image",
        in.settings().pushRegistry()
            + "/"
            + repositoryPath(in.application(), component)
            + ":"
            + revision.substring(0, Math.min(12, revision.length())));
    // Without tag or digest: the template signs imageName@<digest>.
    build.put(
        "imageName",
        in.settings().pushRegistry() + "/" + repositoryPath(in.application(), component));
    build.put(
        "cacheImage",
        in.settings().pushRegistry() + "/cache/" + repositoryPath(in.application(), component));
    ObjectNode metadata = f.objectNode();
    metadata.put("name", name(in.application(), in.run()));
    metadata.put("namespace", NAMESPACE);
    metadata.put("serviceAccount", RUNNER);
    metadata.put("applicationName", in.application());
    metadata.put("componentName", component);
    ObjectNode labels = metadata.putObject("labels");
    labels.put(Constants.LABEL_APPLICATION, in.application());
    if (component != null) {
      labels.put(Constants.LABEL_COMPONENT, component);
    }
    labels.put(LABEL_BUILD_RUN, in.run().getMetadata().getName());
    JsonNode schema =
        in.template().parameters == null ? null : in.template().parameters.openAPIV3Schema;
    JsonNode parameters = Schemas.withDefaults(schema, in.build().parameters);
    List<String> errors = Schemas.validate(schema, parameters);
    if (!errors.isEmpty()) {
      throw new TemplateException("build parameters: " + String.join("; ", errors));
    }
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("build", build);
    vars.put("metadata", metadata);
    vars.put("parameters", parameters);
    JsonNode wf = ENGINE.render(in.template().workflow, vars, Budget.defaults());
    if (!"Workflow".equals(wf.path("kind").asText())) {
      throw new TemplateException("the build template must render an Argo Workflow");
    }
    ObjectNode meta = (ObjectNode) wf.withObject("/metadata");
    meta.put("name", name(in.application(), in.run()));
    meta.put("namespace", NAMESPACE);
    return wf;
  }

  /**
   * A standalone workflow (plan week 21): the template with its parameters only, no component, no
   * source and no image. Template variables: {@code metadata} and {@code parameters}.
   */
  public static JsonNode standaloneWorkflow(
      String application, BuildRun run, BuildTemplateSpec template) {
    JsonNodeFactory f = JsonNodeFactory.instance;
    ObjectNode metadata = f.objectNode();
    metadata.put("name", name(application, run));
    metadata.put("namespace", NAMESPACE);
    metadata.put("serviceAccount", RUNNER);
    metadata.put("applicationName", application);
    ObjectNode labels = metadata.putObject("labels");
    labels.put(Constants.LABEL_APPLICATION, application);
    labels.put(LABEL_BUILD_RUN, run.getMetadata().getName());
    JsonNode schema = template.parameters == null ? null : template.parameters.openAPIV3Schema;
    JsonNode parameters = Schemas.withDefaults(schema, run.getSpec().parameters);
    List<String> errors = Schemas.validate(schema, parameters);
    if (!errors.isEmpty()) {
      throw new TemplateException("workflow parameters: " + String.join("; ", errors));
    }
    Map<String, JsonNode> vars = new LinkedHashMap<>();
    vars.put("metadata", metadata);
    vars.put("parameters", parameters);
    JsonNode wf = ENGINE.render(template.workflow, vars, Budget.defaults());
    if (!"Workflow".equals(wf.path("kind").asText())) {
      throw new TemplateException("the template must render an Argo Workflow");
    }
    ObjectNode meta = (ObjectNode) wf.withObject("/metadata");
    meta.put("name", name(application, run));
    meta.put("namespace", NAMESPACE);
    return wf;
  }

  /** The ManifestWork that runs the workflow on the build cluster, as {@link #EXECUTOR}. */
  public static GenericKubernetesResource work(
      String application, BuildRun run, String cluster, JsonNode workflow) {
    Map<String, Object> spec = new LinkedHashMap<>();
    spec.put(
        "executor",
        Map.of(
            "subject",
            Map.of(
                "type",
                "ServiceAccount",
                "serviceAccount",
                Map.of("namespace", NAMESPACE, "name", EXECUTOR))));
    // SSP deletes the work once the build has finished; the Workflow (and its logs) stays on the
    // build cluster until Argo's TTL removes it. Kept, the work would re-create the Workflow after
    // that TTL and run the build again.
    spec.put("deleteOption", Map.of("propagationPolicy", "Orphan"));
    spec.put(
        "workload",
        Map.of("manifests", List.of(Serialization.jsonMapper().convertValue(workflow, Map.class))));
    spec.put(
        "manifestConfigs",
        List.of(
            Map.of(
                // Created once and then left to Argo: re-applying the manifest would wipe the
                // status Argo writes (the build's phase and digest).
                "updateStrategy",
                Map.of("type", "CreateOnly"),
                "resourceIdentifier",
                Map.of(
                    "group",
                    "argoproj.io",
                    "resource",
                    "workflows",
                    "namespace",
                    NAMESPACE,
                    "name",
                    name(application, run)),
                "feedbackRules",
                List.of(
                    Map.of(
                        "type",
                        "JSONPaths",
                        "jsonPaths",
                        List.of(
                            Map.of("name", "phase", "path", ".status.phase"),
                            Map.of(
                                "name",
                                "digest",
                                "path",
                                ".status.outputs.parameters[?(@.name==\"digest\")].value"),
                            Map.of("name", "message", "path", ".status.message"),
                            Map.of("name", "startedAt", "path", ".status.startedAt"),
                            Map.of("name", "finishedAt", "path", ".status.finishedAt")))))));
    GenericKubernetesResource w = new GenericKubernetesResource();
    w.setApiVersion("work.open-cluster-management.io/v1");
    w.setKind("ManifestWork");
    w.setMetadata(
        new ObjectMetaBuilder()
            .withName(name(application, run))
            .withNamespace(cluster)
            .withLabels(
                Map.of(
                    Constants.LABEL_APPLICATION,
                    application,
                    LABEL_BUILD_RUN,
                    run.getMetadata().getName(),
                    Constants.LABEL_MANAGED,
                    "true"))
            .build());
    w.setAdditionalProperty("spec", spec);
    return w;
  }

  /** The workflow's feedback values from a work's status (phase, digest, message, times). */
  @SuppressWarnings("unchecked")
  public static Map<String, String> feedback(GenericKubernetesResource work) {
    Map<String, String> out = new LinkedHashMap<>();
    if (work == null || !(work.getAdditionalProperties().get("status") instanceof Map<?, ?> st)) {
      return out;
    }
    Object rs = ((Map<String, Object>) st).get("resourceStatus");
    if (!(rs instanceof Map<?, ?> m) || !(m.get("manifests") instanceof List<?> list)) {
      return out;
    }
    for (Object o : list) {
      Map<String, Object> man = (Map<String, Object>) o;
      for (Object v :
          (List<Object>)
              ((Map<String, Object>) man.getOrDefault("statusFeedback", Map.of()))
                  .getOrDefault("values", List.of())) {
        Map<String, Object> val = (Map<String, Object>) v;
        Object s = ((Map<String, Object>) val.getOrDefault("fieldValue", Map.of())).get("string");
        if (s != null) {
          out.put(String.valueOf(val.get("name")), String.valueOf(s));
        }
      }
    }
    return out;
  }
}
