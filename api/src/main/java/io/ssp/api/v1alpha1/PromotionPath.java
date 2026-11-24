package io.ssp.api.v1alpha1;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * An allowed move of a release between environments, for example {@code dv -> te}. A binding to a
 * target environment is only allowed for a release that is healthy in the source.
 *
 * <p>Cluster-scoped. OpenChoreo equivalent: {@code DeploymentPipeline}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("PromotionPath")
@Singular("promotionpath")
@Plural("promotionpaths")
@AdditionalPrinterColumn(name = "Source", jsonPath = ".spec.source")
@AdditionalPrinterColumn(name = "Targets", jsonPath = ".spec.targets")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class PromotionPath extends CustomResource<PromotionPathSpec, Void> {}
