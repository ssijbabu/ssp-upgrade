package io.ssp.sdk;

import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectAccessReviewBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import jakarta.ws.rs.ForbiddenException;

/** Asks the hub whether the caller may do something (SubjectAccessReview), as the observer did. */
public final class Access {
  private Access() {}

  public static boolean allowed(
      KubernetesClient client,
      Caller caller,
      String verb,
      String group,
      String resource,
      String namespace) {
    SubjectAccessReview review =
        new SubjectAccessReviewBuilder()
            .withNewSpec()
            .withUser(caller.user())
            .withGroups(caller.groups())
            .withNewResourceAttributes()
            .withVerb(verb)
            .withGroup(group)
            .withResource(resource)
            .withNamespace(namespace)
            .endResourceAttributes()
            .endSpec()
            .build();
    SubjectAccessReview out = client.authorization().v1().subjectAccessReview().create(review);
    return out.getStatus() != null && Boolean.TRUE.equals(out.getStatus().getAllowed());
  }

  /** Throws 403 unless allowed. */
  public static void require(
      KubernetesClient client,
      Caller caller,
      String verb,
      String group,
      String resource,
      String namespace) {
    if (!allowed(client, caller, verb, group, resource, namespace)) {
      throw new ForbiddenException(
          caller.user()
              + " may not "
              + verb
              + " "
              + resource
              + (namespace == null ? "" : " in " + namespace));
    }
  }

  /** Reading an application's objects: the right to get its components. */
  public static void readApplication(KubernetesClient client, Caller caller, String application) {
    require(client, caller, "get", "ssp.io", "components", "app-" + application);
  }
}
