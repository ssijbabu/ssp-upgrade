package io.ssp.cli;

import io.ssp.modules.clusters.api.Provider;

import org.eclipse.microprofile.config.ConfigProvider;
import picocli.CommandLine.Command;
import picocli.CommandLine.IVersionProvider;

@Command(name = "version", description = "Print the kubectl-ssp version.")
public class VersionCommand implements Runnable {

  @Override
  public void run() {
    System.out.println("kubectl-ssp " + version());
  }

  static String version() {
    return ConfigProvider.getConfig()
        .getOptionalValue("quarkus.application.version", String.class)
        .orElse("dev");
  }

  /** Lets {@code --version} print the same as {@code version}. */
  public static class Provider implements IVersionProvider {
    @Override
    public String[] getVersion() {
      return new String[] {"kubectl-ssp " + version()};
    }
  }
}
