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

  public String text(String path) {
    byte[] b = files.get(normalize(path));
    return b == null ? null : new String(b, StandardCharsets.UTF_8);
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
