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
 * What runs for a component: image, environment, files, endpoints and dependencies. Written by the
 * team or by a build. Lives in {@code app-<application>}.
 *
 * <p>OpenChoreo equivalent: {@code Workload}.
 */
@Group(Constants.GROUP)
@Version(Constants.VERSION)
@Kind("Workload")
@Singular("workload")
@Plural("workloads")
@ShortNames("wl")
@AdditionalPrinterColumn(name = "Component", jsonPath = ".spec.component")
@AdditionalPrinterColumn(name = "Image", jsonPath = ".spec.container.image")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class Workload extends CustomResource<WorkloadSpec, Void> implements Namespaced {}
