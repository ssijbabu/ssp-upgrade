package io.ssp.api.v1alpha1;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.api.model.Namespaced;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * A frozen snapshot of a component: its type and traits as they were, its parameters and its
 * workload. Created by SSP; the spec never changes. Lives in {@code app-<application>}.
 *
 * <p>OpenChoreo equivalent: {@code ComponentRelease}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("ComponentRelease")
@Singular("componentrelease")
@Plural("componentreleases")
@ShortNames("crel")
@AdditionalPrinterColumn(name = "Component", jsonPath = ".spec.component")
@AdditionalPrinterColumn(name = "Type", jsonPath = ".spec.componentType.name")
@AdditionalPrinterColumn(name = "Commit", jsonPath = ".spec.sourceCommit")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ComponentRelease extends CustomResource<ComponentReleaseSpec, Void>
    implements Namespaced {}
