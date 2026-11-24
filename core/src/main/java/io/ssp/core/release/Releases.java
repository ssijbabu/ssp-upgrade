package io.ssp.core.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.OwnerReferenceBuilder;
import io.ssp.api.v1alpha1.ClusterComponentType;
import io.ssp.api.v1alpha1.ClusterComponentTypeSpec;
import io.ssp.api.v1alpha1.ClusterTrait;
import io.ssp.api.v1alpha1.ClusterTraitSpec;
import io.ssp.api.v1alpha1.Component;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.ComponentReleaseSpec;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.ReleaseBindingSpec;
import io.ssp.api.v1alpha1.TraitInstance;
import io.ssp.api.v1alpha1.Workload;
import io.ssp.template.ComponentRenderer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds {@link ComponentRelease}s (plan week 7): a snapshot of a component, its workload, and the
 * specs of its type and traits as they are now, named {@code <component>-<hash>} by a hash of that
 * snapshot. The same inputs give the same release; any change gives a new one.
 */
public final class Releases {

  public static final String LABEL_TYPE = Constants.LABEL_PREFIX + "component-type";
  public static final String LABEL_TYPE_GENERATION =
      Constants.LABEL_PREFIX + "component-type-generation";
  public static final String ANNOTATION_TRAIT_GENERATIONS =
      Constants.LABEL_PREFIX + "trait-generations";

  /** Set on a Workload by a build (plan week 10), or by hand. */
  public static final String ANNOTATION_SOURCE_COMMIT = Constants.LABEL_PREFIX + "source-commit";

  static final ObjectMapper CANONICAL =
      new ObjectMapper()
          .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
          .configure(
              com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true);

  private Releases() {}

  /** Trait names the component uses: the type's embedded traits, then the component's. */
  public static List<String> traitNames(ClusterComponentTypeSpec type, Component component) {
    List<String> out = new ArrayList<>();
    if (type.traits != null) {
      type.traits.forEach(t -> out.add(t.name));
    }
    if (component.getSpec().traits != null) {
      component.getSpec().traits.forEach(t -> out.add(t.name));
    }
    return out.stream().distinct().toList();
  }

  public static ComponentRelease build(
      Component component,
      Workload workload,
      ClusterComponentType type,
      Map<String, ClusterTrait> traits) {
    return build(component, workload, type, traits, Map.of());
  }

  /**
   * The release: the component's type and traits frozen, its workload, and module sections (ADR-013):
   * the component's own sections, merged with what Freeze hooks gave (for example the endpoint
   * types the networking module freezes, or the build module's source repository).
   */
  public static ComponentRelease build(
      Component component,
      Workload workload,
      ClusterComponentType type,
      Map<String, ClusterTrait> traits,
      Map<String, com.fasterxml.jackson.databind.JsonNode> frozenSections) {
    ComponentReleaseSpec spec = new ComponentReleaseSpec();
    spec.component = component.getMetadata().getName();
    spec.componentType = new ComponentReleaseSpec.FrozenType();
    spec.componentType.name = type.getMetadata().getName();
    spec.componentType.spec = CANONICAL.valueToTree(type.getSpec());
    spec.traits = new ArrayList<>();
    Map<String, String> traitGenerations = new TreeMap<>();
    for (var e : new TreeMap<>(traits).entrySet()) {
      ComponentReleaseSpec.FrozenTrait t = new ComponentReleaseSpec.FrozenTrait();
      t.name = e.getKey();
      t.spec = CANONICAL.valueToTree(e.getValue().getSpec());
      spec.traits.add(t);
      traitGenerations.put(e.getKey(), String.valueOf(e.getValue().getMetadata().getGeneration()));
    }
    spec.parameters = component.getSpec().parameters;
    spec.traitInstances =
        component.getSpec().traits == null
            ? new ArrayList<>()
            : new ArrayList<>(component.getSpec().traits);
    spec.workload = workload.getSpec();
    Map<String, String> wa = workload.getMetadata().getAnnotations();
    spec.sourceCommit = wa == null ? null : wa.get(ANNOTATION_SOURCE_COMMIT);
    spec.extensions = new java.util.TreeMap<>();
    if (component.getSpec().extensions != null) {
      component.getSpec().extensions.forEach((k, v) -> spec.extensions.put(k, v.deepCopy()));
    }
    frozenSections.forEach((module, section) -> spec.extensions.merge(module, section, Releases::merge));

    ComponentRelease release = new ComponentRelease();
    release.setSpec(spec);
    Map<String, String> labels = new LinkedHashMap<>();
    labels.put(Constants.LABEL_COMPONENT, spec.component);
    labels.put(LABEL_TYPE, type.getMetadata().getName());
    labels.put(LABEL_TYPE_GENERATION, String.valueOf(type.getMetadata().getGeneration()));
    labels.put(Constants.LABEL_MANAGED, "true");
    StringBuilder tg = new StringBuilder();
    traitGenerations.forEach(
        (k, v) -> tg.append(tg.isEmpty() ? "" : ",").append(k).append('=').append(v));
    release.setMetadata(
        new ObjectMetaBuilder()
            .withName(spec.component + "-" + hash(spec))
            .withNamespace(component.getMetadata().getNamespace())
            .withLabels(labels)
            .withAnnotations(Map.of(ANNOTATION_TRAIT_GENERATIONS, tg.toString()))
            .withOwnerReferences(
                new OwnerReferenceBuilder()
                    .withApiVersion(component.getApiVersion())
                    .withKind(component.getKind())
                    .withName(component.getMetadata().getName())
                    .withUid(component.getMetadata().getUid())
                    .build())
            .build());
    return release;
  }

  /**
   * First 10 hex digits of the SHA-256 of the spec as canonical JSON, in the v1beta1 layout so that
   * releases keep their names across the move to v1beta2 ({@link
   * io.ssp.core.conversion.LegacyShape}). The build section is left out: it says how the image was
   * made, not what runs.
   */
  public static String hash(ComponentReleaseSpec spec) {
    try {
      com.fasterxml.jackson.databind.node.ObjectNode tree =
          io.ssp.core.conversion.LegacyShape.releaseSpecForHash(CANONICAL.valueToTree(spec));
      byte[] json = CANONICAL.writeValueAsBytes(tree);
      byte[] d = MessageDigest.getInstance("SHA-256").digest(json);
      return HexFormat.of().formatHex(d).substring(0, 10);
    } catch (com.fasterxml.jackson.core.JsonProcessingException | NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The renderer input for a release, from its frozen type and traits (never the live ones). */
  public static ComponentRenderer.Input renderInput(
      ComponentRelease release,
      String application,
      String environment,
      ReleaseBindingSpec.Overrides overrides) {
    ComponentReleaseSpec s = release.getSpec();
    ClusterComponentTypeSpec type =
        CANONICAL.convertValue(s.componentType.spec, ClusterComponentTypeSpec.class);
    Map<String, ClusterTraitSpec> traits = new LinkedHashMap<>();
    for (ComponentReleaseSpec.FrozenTrait t : s.traits) {
      traits.put(t.name, CANONICAL.convertValue(t.spec, ClusterTraitSpec.class));
    }
    List<TraitInstance> instances = s.traitInstances == null ? List.of() : s.traitInstances;
    return new ComponentRenderer.Input(
        application,
        s.component,
        environment,
        s.componentType.name,
        type,
        traits,
        s.parameters,
        instances,
        s.workload,
        overrides);
  }

  /** Object sections merge field by field (the hook's fields win); anything else is replaced. */
  static com.fasterxml.jackson.databind.JsonNode merge(
      com.fasterxml.jackson.databind.JsonNode mine, com.fasterxml.jackson.databind.JsonNode hook) {
    if (mine instanceof com.fasterxml.jackson.databind.node.ObjectNode m
        && hook instanceof com.fasterxml.jackson.databind.node.ObjectNode h) {
      com.fasterxml.jackson.databind.node.ObjectNode out = m.deepCopy();
      out.setAll(h);
      return out;
    }
    return hook;
  }

  /** A JSON tree, for templates that need one. */
  static JsonNode tree(Object o) {
    return CANONICAL.valueToTree(o);
  }

  /** Same bytes for the same content. */
  static byte[] canonical(Object o) {
    try {
      return CANONICAL
          .writeValueAsString(CANONICAL.valueToTree(o))
          .getBytes(StandardCharsets.UTF_8);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
