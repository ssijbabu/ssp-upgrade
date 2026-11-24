package io.ssp.controllers;

import io.javaoperatorsdk.operator.api.config.LeaderElectionConfiguration;
import jakarta.inject.Singleton;

/**
 * Two replicas serve the admission webhooks (plan week 9: one failing replica must not let writes
 * through unchecked); only the leader runs the controllers. The lease is in the pod's namespace.
 */
@Singleton
public class LeaderElection extends LeaderElectionConfiguration {

  public LeaderElection() {
    super("ssp-controllers");
  }
}
