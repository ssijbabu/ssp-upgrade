package io.ssp.modules.build;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.ssp.api.v1alpha1.Component;
import io.ssp.modules.build.api.BuildSpec;
import io.ssp.sdk.Extensions;
import io.ssp.sdk.StatusExtensions;
import java.util.function.Consumer;

/**
 * The build module's report on a Component ({@code status.extensions.build}, ADR-013 contract 4):
 * the last commit it built and the latest build. Written under the module's own field manager.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class BuildStatus {
  public String lastBuiltRevision;
  public String latestBuild;

  public static BuildStatus of(Component c) {
    BuildStatus s =
        c.getStatus() == null
            ? null
            : Extensions.get(c.getStatus().extensions, BuildSpec.SECTION, BuildStatus.class);
    return s == null ? new BuildStatus() : s;
  }

  public static void update(KubernetesClient client, Component c, Consumer<BuildStatus> change) {
    BuildStatus s = of(c);
    change.accept(s);
    StatusExtensions.apply(client, c, BuildSpec.SECTION, s);
  }
}
