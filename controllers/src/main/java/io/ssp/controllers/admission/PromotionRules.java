package io.ssp.controllers.admission;

import io.ssp.api.v1alpha1.Conditions;
import io.ssp.api.v1alpha1.PromotionPath;
import io.ssp.api.v1alpha1.ReleaseBinding;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Promotion at admission (plan week 9, KEP "Git, Flux and Promotion"): a binding to an environment
 * that a {@link PromotionPath} leads to (for example te, from dv) must pin a release, and that
 * release must run, Ready, in one of the path's source environments. Environments no path leads to
 * (dv) take any release. A rollback is the exception: a release the binding ran before (its
 * status.history) passed this check when it came, so it may come back without running in the source
 * again. Applies to every writer, Flux included.
 */
public final class PromotionRules {

  private PromotionRules() {}

  /**
   * Problems with {@code binding}, given the promotion paths and the other bindings in its
   * namespace; empty when it may be written.
   */
  public static List<String> validate(
      ReleaseBinding binding, List<PromotionPath> paths, List<ReleaseBinding> siblings) {
    return validate(binding, paths, siblings, null);
  }

  /**
   * As {@link #validate(ReleaseBinding, List, List)}, with the stored binding ({@code old}, null on
   * create) whose history allows a rollback.
   */
  public static List<String> validate(
      ReleaseBinding binding,
      List<PromotionPath> paths,
      List<ReleaseBinding> siblings,
      ReleaseBinding old) {
    String env = binding.getSpec().environment;
    List<String> sources = new ArrayList<>();
    for (PromotionPath p : paths) {
      if (p.getSpec().targets != null && p.getSpec().targets.contains(env)) {
        sources.add(p.getSpec().source);
      }
    }
    if (sources.isEmpty()) {
      return List.of();
    }
    String release = binding.getSpec().release;
    String from = String.join(" or ", sources);
    if (release == null || release.isBlank()) {
      return List.of(
          env
              + " is promoted to from "
              + from
              + ": a "
              + env
              + " binding must pin a release (spec.release)");
    }
    if (ranBefore(release, old)
        || siblings.stream().anyMatch(b -> sameBinding(b, binding) && ranBefore(release, b))) {
      return List.of();
    }
    List<String> why = new ArrayList<>();
    for (String source : sources) {
      Optional<ReleaseBinding> running =
          siblings.stream()
              .filter(b -> source.equals(b.getSpec().environment))
              .filter(b -> b.getStatus() != null && release.equals(b.getStatus().release))
              .findFirst();
      if (running.isEmpty()) {
        why.add("no " + source + " binding runs it");
        continue;
      }
      ReleaseBinding b = running.get();
      if (Conditions.isTrue(b.getStatus().conditions, Conditions.READY)
          && !"Undeploy".equals(b.getSpec().state)) {
        return List.of();
      }
      String msg =
          Conditions.find(b.getStatus().conditions, Conditions.READY)
              .map(c -> c.getMessage())
              .orElse("no status yet");
      why.add(
          "it is not healthy in " + source + " (" + b.getMetadata().getName() + ": " + msg + ")");
    }
    return List.of(
        "release " + release + " cannot be promoted to " + env + ": " + String.join("; ", why));
  }

  /** Whether {@code stored} (the binding as the cluster has it) ran {@code release} before. */
  static boolean ranBefore(String release, ReleaseBinding stored) {
    return stored != null
        && stored.getStatus() != null
        && stored.getStatus().history != null
        && stored.getStatus().history.stream().anyMatch(h -> release.equals(h.release));
  }

  private static boolean sameBinding(ReleaseBinding a, ReleaseBinding b) {
    return a.getMetadata() != null
        && b.getMetadata() != null
        && a.getMetadata().getName() != null
        && a.getMetadata().getName().equals(b.getMetadata().getName());
  }

  /** On an update, promotion is only checked again when the pinned release changes. */
  public static boolean releaseChanged(ReleaseBinding old, ReleaseBinding updated) {
    String a = old == null ? null : old.getSpec().release;
    String b = updated.getSpec().release;
    return old == null || (a == null ? b != null : !a.equals(b));
  }
}
