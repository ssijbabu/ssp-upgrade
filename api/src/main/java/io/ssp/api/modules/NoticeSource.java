package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * Resources of a module whose changes the portal is told about (ADR-013 contract 8).
 * Cluster-scoped.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("NoticeSource")
@Singular("noticesource")
@Plural("noticesources")
public class NoticeSource extends CustomResource<NoticeSourceSpec, Void> {}
