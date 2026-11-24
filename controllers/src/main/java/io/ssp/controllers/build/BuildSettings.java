package io.ssp.controllers.build;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.util.Optional;

/**
 * Where builds push and clusters pull (plan week 10). Locally: the hub's registry, pushed to on the
 * hub node's port and pulled as localhost:5000 through the ssp-local-registry add-on.
 */
@ConfigMapping(prefix = "ssp.build")
public interface BuildSettings {

  /** Registry the build pushes to, as the build cluster reaches it. */
  @WithDefault("hub-control-plane:30500")
  String pushRegistry();

  /** The same registry as clusters pull from it (in Workload images). */
  @WithDefault("localhost:5000")
  String pullRegistry();

  /**
   * "from=to": rewrites repository URLs for the build cluster, for example the in-hub Gitea address
   * to the hub node's port.
   */
  Optional<String> gitUrlRewrite();

  default String gitUrl(String url) {
    if (url == null || gitUrlRewrite().isEmpty()) {
      return url;
    }
    String[] r = gitUrlRewrite().get().split("=", 2);
    return r.length == 2 ? url.replace(r[0], r[1]) : url;
  }
}
