package io.ssp.core.modules;

import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A pulled module artifact (ADR-011): its {@code module.yaml}, its chart, and the files of its
 * folders by path ({@code addons/...}, {@code portal/views/...}).
 */
public record Artifact(
    String reference, String digest, String moduleYaml, byte[] chart, Map<String, byte[]> files) {

  public Artifact {
    files = new LinkedHashMap<>(files);
  }

  /**
   * A file of the folders, or of the chart: the chart travels as a Helm package, so {@code
   * chart/values.schema.json} (the chart folder in the package, then the file) is read from it.
   */
  public String text(String path) {
    byte[] b = files.get(normalize(path));
    if (b == null) {
      b = chartFile(normalize(path));
    }
    return b == null ? null : new String(b, StandardCharsets.UTF_8);
  }

  /** {@code <chart folder>/<file>}: the file at the root of the packaged chart, or null. */
  byte[] chartFile(String path) {
    int slash = path.indexOf('/');
    if (chart == null || slash < 0) {
      return null;
    }
    String inChart = path.substring(slash + 1);
    try (var tar =
        new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(chart)))) {
      for (var e = tar.getNextEntry(); e != null; e = tar.getNextEntry()) {
        String name = e.getName();
        int top = name.indexOf('/');
        if (!e.isDirectory() && top > 0 && name.substring(top + 1).equals(inChart)) {
          return tar.readAllBytes();
        }
      }
    } catch (java.io.IOException e) {
      return null;
    }
    return null;
  }

  public boolean has(String path) {
    return files.containsKey(normalize(path));
  }

  /** Files matching a glob ({@code platform/**}{@code /*.yaml}), in path order. */
  public List<String> glob(String pattern) {
    PathMatcher m = FileSystems.getDefault().getPathMatcher("glob:" + normalize(pattern));
    List<String> out = new ArrayList<>();
    for (String p : files.keySet()) {
      if (m.matches(java.nio.file.Path.of(p))) {
        out.add(p);
      }
    }
    out.sort(String::compareTo);
    return out;
  }

  /** Every listed path or glob, expanded. */
  public List<String> expand(List<String> patterns) {
    List<String> out = new ArrayList<>();
    for (String p : patterns) {
      if (p.contains("*") || p.contains("?")) {
        out.addAll(glob(p));
      } else if (has(p)) {
        out.add(normalize(p));
      }
    }
    return out;
  }

  static String normalize(String p) {
    String s = p.startsWith("./") ? p.substring(2) : p;
    return s.startsWith("/") ? s.substring(1) : s;
  }
}
