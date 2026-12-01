package io.ssp.modules.clusters.api;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.*;

/**
 * One cluster requested by a team (or by platform engineers for shared and platform clusters).
 * Requested through a pull request to the {@code fleet} repository ({@code np/} or {@code pr/},
 * ADR-015); SSP provisions it with Cluster API and, from plan week 3, registers it with OCM.
 *
 * <p>Cluster-scoped.
 */
@Group("clusters.ssp.io")
@Version(Constants.VERSION)
@Kind("KubernetesCluster")
@Singular("kubernetescluster")
@Plural("kubernetesclusters")
@ShortNames("kc")
@AdditionalPrinterColumn(name = "Type", jsonPath = ".spec.type")
@AdditionalPrinterColumn(name = "Team", jsonPath = ".spec.team")
@AdditionalPrinterColumn(name = "Env", jsonPath = ".spec.environment")
@AdditionalPrinterColumn(name = "Version", jsonPath = ".spec.version")
@AdditionalPrinterColumn(name = "Phase", jsonPath = ".status.phase")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class KubernetesCluster
    extends CustomResource<KubernetesClusterSpec, KubernetesClusterStatus> {
  @Override
  protected KubernetesClusterStatus initStatus() {
    return new KubernetesClusterStatus();
  }
}
