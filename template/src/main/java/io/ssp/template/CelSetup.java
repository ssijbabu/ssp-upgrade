package io.ssp.template;

import dev.cel.bundle.Cel;
import dev.cel.bundle.CelBuilder;
import dev.cel.bundle.CelFactory;
import dev.cel.common.CelOptions;
import dev.cel.common.types.SimpleType;
import dev.cel.extensions.CelExtensions;
import dev.cel.parser.CelStandardMacro;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The CEL environment for templates: OpenChoreo's extensions (optional types, strings, encoders,
 * math, lists, sets, two-variable comprehensions) and SSP's {@code oc_*} functions. Every top-level
 * variable is {@code dyn}; one environment is built per set of variable names.
 */
final class CelSetup {

  /** Cap on loop iterations in one comprehension. */
  static final int MAX_ITERATIONS = 10_000;

  static final CelOptions OPTIONS =
      CelOptions.current()
          .enableOptionalSyntax(true)
          .comprehensionMaxIterations(MAX_ITERATIONS)
          .maxParseRecursionDepth(64)
          .build();

  private static final ConcurrentHashMap<SortedSet<String>, Cel> ENVS = new ConcurrentHashMap<>();

  private CelSetup() {}

  static Cel forVariables(Set<String> names) {
    return ENVS.computeIfAbsent(new TreeSet<>(names), CelSetup::build);
  }

  @SuppressWarnings("deprecation")
  private static Cel build(SortedSet<String> names) {
    CelBuilder b =
        CelFactory.standardCelBuilder()
            .setOptions(OPTIONS)
            .setStandardMacros(CelStandardMacro.STANDARD_MACROS)
            .addMacros(CustomFunctions.macros())
            .addCompilerLibraries(
                CelExtensions.optional(),
                CelExtensions.strings(),
                CelExtensions.encoders(OPTIONS),
                CelExtensions.math(OPTIONS),
                CelExtensions.lists(),
                CelExtensions.sets(OPTIONS),
                CelExtensions.comprehensions())
            .addRuntimeLibraries(
                CelExtensions.optional(),
                CelExtensions.strings(),
                CelExtensions.encoders(OPTIONS),
                CelExtensions.math(OPTIONS),
                CelExtensions.lists(),
                CelExtensions.sets(OPTIONS),
                CelExtensions.comprehensions())
            .addFunctionDeclarations(CustomFunctions.declarations())
            .addFunctionBindings(CustomFunctions.bindings());
    names.forEach(n -> b.addVar(n, SimpleType.DYN));
    return b.build();
  }
}
