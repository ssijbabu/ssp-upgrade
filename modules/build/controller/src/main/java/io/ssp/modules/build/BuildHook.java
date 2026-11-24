package io.ssp.modules.build;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.modules.Hooks;
import io.ssp.api.v1alpha1.Application;
import io.ssp.modules.build.api.BuildSpec;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.RenderHookServer;
import jakarta.ws.rs.Path;

/**
 * Freeze (ADR-013 contract 6): a release records where its source is, so production can rebuild it
 * (plan week 12). The component's build section is frozen with the application's repository filled
 * in when the section names none.
 */
@Path("/render/v1")
public class BuildHook extends RenderHookServer {
  private final KubernetesClient client;

  public BuildHook(KubernetesClient client) {
    this.client = client;
  }

  @Override
  protected Hooks.Response freeze(Hooks.Request request) {
    BuildSpec build =
        Extensions.get(request.component, "/spec", BuildSpec.SECTION, BuildSpec.class);
    Hooks.Response r = new Hooks.Response();
    if (build == null) {
      return r;
    }
    if (build.repository == null) {
      Application app = client.resources(Application.class).withName(request.application).get();
      if (app != null && app.getSpec().repository != null) {
        build.repository = app.getSpec().repository.url;
      }
    }
    ObjectNode section = (ObjectNode) Extensions.tree(build);
    r.section = section;
    return r;
  }
}
