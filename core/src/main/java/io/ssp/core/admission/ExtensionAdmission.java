package io.ssp.core.admission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.api.model.StatusBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionRequest;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponse;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionResponseBuilder;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReview;
import io.fabric8.kubernetes.api.model.admission.v1.AdmissionReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ExtensionSchema;
import io.ssp.api.modules.Module;
import io.ssp.template.Schemas;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jboss.logging.Logger;

/**
 * Admission for module sections and module status (ADR-013 contracts 1 and 4), on every core kind
 * that has {@code extensions}:
 *
 * <ul>
 *   <li>{@code spec.extensions.<module>} is refused when the module is not enabled, and validated
 *       against the module's {@link ExtensionSchema} ({@code <kind>.<section>}).
 *   <li>On the status subresource, a module's service account ({@code
 *       system:serviceaccount:ssp-module-<module>:...}) may change only {@code
 *       status.extensions.<module>} and conditions whose type starts with its group.
 * </ul>
 */
@Path("/admission/extensions")
@ApplicationScoped
public class ExtensionAdmission {
  private static final Logger LOG = Logger.getLogger(ExtensionAdmission.class);
  static final String MODULE_SA_PREFIX = "system:serviceaccount:ssp-module-";

  private final Supplier<Set<String>> enabled;
  private final Function<String, ExtensionSchema> schemas;

  public ExtensionAdmission(KubernetesClient client) {
    this(
        () ->
            client.resources(Module.class).list().getItems().stream()
                .filter(m -> m.getSpec() != null && m.getSpec().enabled)
                .map(m -> m.getMetadata().getName())
                .collect(Collectors.toSet()),
        name -> client.resources(ExtensionSchema.class).withName(name).get());
  }

  ExtensionAdmission(Supplier<Set<String>> enabled, Function<String, ExtensionSchema> schemas) {
    this.enabled = enabled;
    this.schemas = schemas;
  }

  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public String review(String body) {
    AdmissionReview review = Serialization.unmarshal(body, AdmissionReview.class);
    AdmissionResponse response = decide(review.getRequest());
    return Serialization.asJson(
        new AdmissionReviewBuilder()
            .withApiVersion(review.getApiVersion())
            .withKind("AdmissionReview")
            .withResponse(response)
            .build());
  }

  AdmissionResponse decide(AdmissionRequest request) {
    AdmissionResponseBuilder response = new AdmissionResponseBuilder().withUid(request.getUid());
    if ("DELETE".equals(request.getOperation())) {
      return response.withAllowed(true).build();
    }
    JsonNode object = Serialization.jsonMapper().valueToTree(request.getObject());
    JsonNode old =
        request.getOldObject() == null
            ? null
            : Serialization.jsonMapper().valueToTree(request.getOldObject());
    String kind =
        request.getKind() == null ? object.path("kind").asText() : request.getKind().getKind();
    List<String> problems = new ArrayList<>();
    if ("status".equals(request.getSubResource())) {
      String user = request.getUserInfo() == null ? "" : request.getUserInfo().getUsername();
      if (user != null && user.startsWith(MODULE_SA_PREFIX)) {
        String module =
            user.substring(MODULE_SA_PREFIX.length(), user.indexOf(':', MODULE_SA_PREFIX.length()));
        problems.addAll(statusOwnership(module, old, object));
      }
    } else {
      problems.addAll(
          sections(
              kind,
              object.path("spec").path("extensions"),
              old == null ? null : old.path("spec").path("extensions")));
    }
    if (problems.isEmpty()) {
      return response.withAllowed(true).build();
    }
    String message = String.join("; ", problems);
    LOG.infof("refused %s of %s %s: %s", request.getOperation(), kind, request.getName(), message);
    return response
        .withAllowed(false)
        .withStatus(
            new StatusBuilder().withCode(422).withReason("Invalid").withMessage(message).build())
        .build();
  }

  /** Problems with the module sections of an object of this kind. */
  List<String> sections(String kind, JsonNode extensions, JsonNode oldExtensions) {
    List<String> problems = new ArrayList<>();
    if (extensions == null || !extensions.isObject() || extensions.isEmpty()) {
      return problems;
    }
    Set<String> on = enabled.get();
    for (Iterator<Map.Entry<String, JsonNode>> it = extensions.fields(); it.hasNext(); ) {
      var e = it.next();
      String module = e.getKey();
      boolean unchanged = oldExtensions != null && e.getValue().equals(oldExtensions.path(module));
      if (!on.contains(module)) {
        // A section that did not change stays (a module being removed must not block other edits).
        if (!unchanged) {
          problems.add(
              "spec.extensions." + module + ": module " + module + " is not enabled on this hub");
        }
        continue;
      }
      ExtensionSchema schema =
          schemas.apply(kind.toLowerCase(java.util.Locale.ROOT) + "." + module);
      if (schema == null) {
        problems.add(
            "spec.extensions." + module + ": module " + module + " has no section for " + kind);
        continue;
      }
      for (String err : Schemas.validate(schema.getSpec().storageSchema(), e.getValue())) {
        problems.add("spec.extensions." + module + ": " + err);
      }
    }
    return problems;
  }

  /** What a module changed in a status beyond its own section and conditions. */
  static List<String> statusOwnership(String module, JsonNode old, JsonNode object) {
    List<String> problems = new ArrayList<>();
    ObjectNode before = strip(old == null ? null : old.path("status"), module);
    ObjectNode after = strip(object.path("status"), module);
    if (!before.equals(after)) {
      problems.add(
          "module "
              + module
              + " may change only status.extensions."
              + module
              + " and conditions of its own group");
    }
    return problems;
  }

  /** The status without the module's section and conditions. */
  private static ObjectNode strip(JsonNode status, String module) {
    ObjectNode s =
        status == null || !status.isObject()
            ? Serialization.jsonMapper().createObjectNode()
            : (ObjectNode) status.deepCopy();
    if (s.path("extensions").isObject()) {
      ((ObjectNode) s.get("extensions")).remove(module);
      if (s.get("extensions").isEmpty()) {
        s.remove("extensions");
      }
    }
    if (s.path("conditions").isArray()) {
      var kept = Serialization.jsonMapper().createArrayNode();
      for (JsonNode c : s.get("conditions")) {
        String type = c.path("type").asText();
        if (!(type.startsWith(module + ".ssp.io/") || type.startsWith(module + "/"))) {
          kept.add(c);
        }
      }
      s.set("conditions", kept);
    }
    return s;
  }
}
