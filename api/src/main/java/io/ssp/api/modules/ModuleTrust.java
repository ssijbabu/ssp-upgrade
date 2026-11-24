package io.ssp.api.modules;

import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Kind;
import io.fabric8.kubernetes.model.annotation.Plural;
import io.fabric8.kubernetes.model.annotation.Singular;
import io.fabric8.kubernetes.model.annotation.Version;
import io.ssp.api.v1alpha1.Constants;

/**
 * Which registries and signers this hub accepts modules from, and which privileged modules it
 * allows. Cluster-scoped.
 */
@Group(Constants.GROUP)
@Version(Constants.MODULES_VERSION)
@Kind("ModuleTrust")
@Singular("moduletrust")
@Plural("moduletrusts")
public class ModuleTrust extends CustomResource<ModuleTrustSpec, Void> {}
