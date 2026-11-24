package io.ssp.modules.supplychain;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.ComponentRelease;
import io.ssp.api.v1alpha1.Constants;
import io.ssp.api.v1alpha1.ReleaseBinding;
import io.ssp.modules.build.api.BuildRun;
import io.ssp.modules.build.api.BuildRunSpec;
import io.ssp.modules.build.api.BuildSpec;
import io.ssp.modules.supplychain.api.RebuildPolicy;
import io.ssp.sdk.Conditions;
import io.ssp.sdk.Events;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import jakarta.ws.rs.Path;
import java.util.Map;
import org.jboss.logging.Logger;

/**
 * PreRender (ADR-013 contract 6), in environments with a {@link RebuildPolicy}: the release's
 * recorded commit is built again on this stack's build cluster and the binding runs that image,
 * never the exported one (SR-3). Until the rebuild succeeds the binding waits; what runs keeps
 * running. The gate {@code supplychain.ssp.io/Rebuilt} says whether the rebuild is done.
 */
@Path("/render/v1")
public class RebuildHook extends RenderHookServer {
  private static final Logger LOG = Logger.getLogger(RebuildHook.class);
  public static final String GROUP = "supplychain.ssp.io";
  public static final String MODULE = "supply-chain";

  private final KubernetesClient client;

  public RebuildHook(KubernetesClient client) {
    this.client = client;
  }

  /** {@code ReleaseBinding.status.extensions.supply-chain}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Status {
    public Rebuild rebuild;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Rebuild {
    public String buildRun;
    public String phase;
    public String image;
    public String exportedImage;
    public Boolean reproducible;
  }

  @Override
  protected Hooks.Response preRender(Hooks.Request request) {
    RebuildPolicy policy = policy(request.environment);
    if (policy == null) {
      return nothing();
    }
    ReleaseBinding b =
        Serialization.jsonMapper().convertValue(request.binding, ReleaseBinding.class);
    ComponentRelease release =
        Serialization.jsonMapper().convertValue(request.release, ComponentRelease.class);
    String releaseName = release.getMetadata().getName();
    BuildSpec build =
        Extensions.get(release.getSpec().extensions, BuildSpec.SECTION, BuildSpec.class);
    if (release.getSpec().sourceCommit == null || build == null) {
      return failWith(
          "NotRebuildable",
          "release "
              + releaseName
              + " has no recorded commit and build; environment "
              + request.environment
              + " runs rebuilt images only");
    }
    String ns = b.getMetadata().getNamespace();
    String runName = rebuildName(releaseName);
    BuildRun run = client.resources(BuildRun.class).inNamespace(ns).withName(runName).get();
    if (run == null) {
      run = new BuildRun();
      run.setMetadata(
          new ObjectMetaBuilder()
              .withName(runName)
              .withNamespace(ns)
              .withLabels(
                  Map.of(
                      Constants.LABEL_COMPONENT,
                      release.getSpec().component,
                      Constants.LABEL_RELEASE,
                      releaseName,
                      Constants.LABEL_MANAGED,
                      "true"))
              .build());
      BuildRunSpec spec = new BuildRunSpec();
      spec.component = release.getSpec().component;
      spec.revision = release.getSpec().sourceCommit;
      spec.release = releaseName;
      spec.build = build;
      run.setSpec(spec);
      client.resource(run).create();
      LOG.infof("binding %s/%s: rebuilding %s", ns, b.getMetadata().getName(), releaseName);
    }
    Rebuild r = new Rebuild();
    r.buildRun = runName;
    Map<String, String> ra = release.getMetadata().getAnnotations();
    r.exportedImage = ra == null ? null : ra.get(Constants.ANNOTATION_EXPORTED_IMAGE);
    r.phase =
        run.getStatus() == null || run.getStatus().phase == null
            ? "Pending"
            : run.getStatus().phase;
    Status status = new Status();
    status.rebuild = r;
    Hooks.Response out;
    if ("Failed".equals(r.phase)) {
      Events.warning(client, b, "RebuildFailed", "the rebuild of " + releaseName + " failed");
      out =
          failWith(
              "RebuildFailed",
              "the rebuild of " + releaseName + " failed: " + run.getStatus().message);
    } else if (!"Succeeded".equals(r.phase) || run.getStatus().image == null) {
      out =
          waitFor(
              "WaitingForRebuild",
              "rebuilding "
                  + releaseName
                  + " from "
                  + release.getSpec().sourceCommit
                  + " (BuildRun "
                  + runName
                  + ")",
              20);
      out.pendingRelease = releaseName;
    } else {
      r.image = run.getStatus().image;
      r.reproducible =
          r.exportedImage == null ? null : digest(r.image).equals(digest(r.exportedImage));
      if (policy.getSpec().requireReproducible && Boolean.FALSE.equals(r.reproducible)) {
        out =
            failWith(
                "NotReproducible",
                "the rebuilt image "
                    + digest(r.image)
                    + " differs from the exported "
                    + digest(r.exportedImage));
      } else {
        out = new Hooks.Response();
        out.image = r.image;
      }
    }
    out.status = Extensions.tree(status);
    out.conditions.add(Conditions.of(GROUP, "Rebuilt", r.image != null, r.phase, r.buildRun));
    return out;
  }

  RebuildPolicy policy(String environment) {
    return io.ssp.sdk.Policies.forTarget(
        client,
        RebuildPolicy.class,
        x ->
            x.getSpec() == null || x.getSpec().targetRef == null
                ? null
                : new io.ssp.sdk.Policies.TargetRef(
                    x.getSpec().targetRef.group,
                    x.getSpec().targetRef.kind,
                    x.getSpec().targetRef.name),
        "Environment",
        environment);
  }

  static String rebuildName(String release) {
    String n = release + "-rebuild";
    return n.length() <= 63 ? n : n.substring(0, 63);
  }

  static String digest(String image) {
    int at = image.indexOf('@');
    return at < 0 ? image : image.substring(at + 1);
  }
}
