package io.ssp.cli;

import io.quarkus.picocli.runtime.annotations.TopCommand;
import picocli.CommandLine.Command;

/** {@code kubectl ssp}: the command-line interface to SSP. */
@TopCommand
@Command(
    name = "kubectl-ssp",
    mixinStandardHelpOptions = true,
    versionProvider = VersionCommand.Provider.class,
    description = "Self-Service Platform on OCM.",
    subcommands = {
      VersionCommand.class,
      ContextCommand.class,
      ClusterCommand.class,
      ComponentCommands.ScaffoldCommand.class,
      ComponentCommands.Render.class,
      DeliveryCommands.Status.class,
      DeliveryCommands.Tree.class,
      PromotionCommands.Promote.class,
      PromotionCommands.History.class,
      ReleaseCommands.class,
      ModuleCommands.class,
      RunCommand.class
    })
public class SspCommand {}
