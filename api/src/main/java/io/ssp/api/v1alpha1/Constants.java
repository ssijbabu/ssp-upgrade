package io.ssp.api.v1alpha1;

/** API group, version and the labels SSP puts on the objects it creates. */
public final class Constants {

  /** Placeholder API group (KEP open question 8). */
  public static final String GROUP = "ssp.io";

  public static final String VERSION = "v1beta2";

  public static final String LABEL_PREFIX = "ssp.io/";

  /** Name of the {@code KubernetesCluster} that owns an object. */
  public static final String LABEL_CLUSTER = LABEL_PREFIX + "cluster";

  public static final String LABEL_TEAM = LABEL_PREFIX + "team";

  public static final String LABEL_ENVIRONMENT = LABEL_PREFIX + "environment";

  public static final String LABEL_STACK = LABEL_PREFIX + "stack";

  public static final String LABEL_TYPE = LABEL_PREFIX + "cluster-type";

  /** application, build or observe (plan week 10: builds run on build clusters). */
  public static final String LABEL_PLANE = LABEL_PREFIX + "plane";

  /** Name of the {@code Application} that owns an object. */
  public static final String LABEL_APPLICATION = LABEL_PREFIX + "application";

  public static final String LABEL_COMPONENT = LABEL_PREFIX + "component";

  public static final String LABEL_RELEASE_BINDING = LABEL_PREFIX + "release-binding";

  /** Prefix of every application's hub namespace: {@code app-<application>}. */
  public static final String APPLICATION_NAMESPACE_PREFIX = "app-";

  /** ClusterRole bound to an application's owner groups in {@code app-<application>}. */
  public static final String APPLICATION_TEAM_ROLE = "ssp-application-team";

  /** Set on every object SSP creates, so they can be found and cleaned up. */
  public static final String LABEL_MANAGED = LABEL_PREFIX + "managed";

  /** On a BuildRun that rebuilds a release, and on the ReleaseBinding that asked for it. */
  public static final String LABEL_RELEASE = LABEL_PREFIX + "release";

  /** Export (plan week 12): the stack a release was exported from. */
  public static final String ANNOTATION_EXPORTED_FROM = LABEL_PREFIX + "exported-from";

  /** Export schema version a release was written in; a hub refuses versions it does not know. */
  public static final String ANNOTATION_EXPORT_SCHEMA = LABEL_PREFIX + "export-schema";

  /** The export schema versions this SSP reads. */
  public static final java.util.List<String> EXPORT_SCHEMAS = java.util.List.of("1");

  /** The image non-production built and ran, recorded by the export (for the rebuild check). */
  public static final String ANNOTATION_EXPORTED_IMAGE = LABEL_PREFIX + "exported-image";

  /** Team name for clusters shared by several teams (SR-8). */
  public static final String SHARED_TEAM = "shared";

  /** Team name for platform clusters such as {@code np-build}. */
  public static final String PLATFORM_TEAM = "platform";

  /** A DNS label of at most 32 characters: names of environments, teams and clusters. */
  public static final String DNS_LABEL = "^[a-z0-9]([-a-z0-9]{0,30}[a-z0-9])?$";

  /** API version of the module framework kinds (ModuleDefinition, Module, ...). */
  public static final String MODULES_VERSION = "v1alpha1";

  /** Label on every object a module brought: its name. */
  public static final String LABEL_MODULE = LABEL_PREFIX + "module";

  /** On rendered objects: the module (render hook) that produced or last changed them. */
  public static final String ANNOTATION_RENDERED_BY = LABEL_PREFIX + "rendered-by";

  private Constants() {}
}
