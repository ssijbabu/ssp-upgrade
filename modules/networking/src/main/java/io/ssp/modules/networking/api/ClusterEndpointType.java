package io.ssp.modules.networking.api;

import io.ssp.api.v1alpha1.*;

import io.fabric8.crd.generator.annotation.AdditionalPrinterColumn;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.ShortNames;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;

/**
 * How a protocol's endpoints are exposed for each visibility (plan week 17): the routes and network
 * policies SSP renders for a workload endpoint with that visibility. One per protocol, named after
 * it in lower case ({@code http}, {@code grpc}, {@code tcp}, {@code udp}); GraphQL and WebSocket
 * endpoints use {@code http}.
 *
 * <p>Cluster-scoped, written by platform engineers. Frozen into each release like component types.
 * Template variables: {@code metadata}, {@code workload}, {@code gateway} (external), {@code
 * internalGateway}, {@code endpoint} (name, type, port, basePath, visibility, weights).
 */
@Group("networking.ssp.io")
@Version(Constants.VERSION)
@Kind("ClusterEndpointType")
@Singular("clusterendpointtype")
@Plural("clusterendpointtypes")
@ShortNames("cet")
@AdditionalPrinterColumn(
    name = "Age",
    jsonPath = ".metadata.creationTimestamp",
    type = AdditionalPrinterColumn.Type.DATE)
public class ClusterEndpointType extends CustomResource<ClusterEndpointTypeSpec, Void> {}
