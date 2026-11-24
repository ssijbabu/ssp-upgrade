package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

/**
 * Pulls module artifacts from an OCI registry (distribution API v2): the manifest of a tag, then
 * its layers by media type (ADR-011). Anonymous access and bearer-token challenges are supported;
 * {@code localhost}, {@code *.local} and {@code *.svc} registries are reached over plain HTTP.
 */
public class OciClient {
  public static final String MANIFEST_MEDIA = "application/vnd.ssp.module.manifest.v1+yaml";
  public static final String CHART_MEDIA = "application/vnd.cncf.helm.chart.content.v1.tar+gzip";
  public static final String FOLDER_MEDIA = "application/vnd.ssp.module.folder.v1.tar+gzip";
  public static final String FOLDER_ANNOTATION = "io.ssp.folder";
  static final String ACCEPT =
      "application/vnd.oci.image.manifest.v1+json, application/vnd.oci.artifact.manifest.v1+json";

  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(5))
          .followRedirects(HttpClient.Redirect.NORMAL)
          .build();
  private final Map<String, String> tokens = new java.util.concurrent.ConcurrentHashMap<>();
  private final Map<String, Artifact> byDigest = new java.util.concurrent.ConcurrentHashMap<>();

  /** {@code oci://host/repo/path} and a tag or digest. */
  public record Ref(String host, String repository, String reference) {
    public static Ref parse(String oci, String tagOrDigest) {
      String s = oci.startsWith("oci://") ? oci.substring(6) : oci;
      int slash = s.indexOf('/');
      return new Ref(s.substring(0, slash), s.substring(slash + 1), tagOrDigest);
    }

    String base() {
      boolean plain =
          host.startsWith("localhost")
              || host.startsWith("127.")
              || host.contains(".local")
              || host.contains(".svc")
              || host.startsWith("kind-registry");
      return (plain ? "http://" : "https://") + host + "/v2/" + repository;
    }
  }

  /** Resolves a tag to the digest of its manifest (HEAD), without downloading layers. */
  public String digest(Ref ref) throws IOException {
    HttpResponse<byte[]> res = get(ref, ref.base() + "/manifests/" + ref.reference(), ACCEPT, true);
    String d = res.headers().firstValue("Docker-Content-Digest").orElse(null);
    if (d == null) {
      d = "sha256:" + sha256(res.body());
    }
    return d;
  }

  /** The manifest as JSON. */
  public JsonNode manifest(Ref ref) throws IOException {
    HttpResponse<byte[]> res =
        get(ref, ref.base() + "/manifests/" + ref.reference(), ACCEPT, false);
    return Serialization.jsonMapper().readTree(res.body());
  }

  /** The artifact at the digest: module.yaml, chart and folders. Cached by digest. */
  public Artifact pull(Ref ref) throws IOException {
    String digest = ref.reference().startsWith("sha256:") ? ref.reference() : digest(ref);
    Artifact cached = byDigest.get(digest);
    if (cached != null) {
      return cached;
    }
    Ref pinned = new Ref(ref.host(), ref.repository(), digest);
    JsonNode manifest = manifest(pinned);
    String moduleYaml = null;
    byte[] chart = null;
    Map<String, byte[]> files = new LinkedHashMap<>();
    for (JsonNode layer : manifest.path("layers")) {
      String media = layer.path("mediaType").asText();
      byte[] blob = blob(pinned, layer.path("digest").asText());
      switch (media) {
        case MANIFEST_MEDIA -> moduleYaml = new String(blob, StandardCharsets.UTF_8);
        case CHART_MEDIA -> chart = blob;
        case FOLDER_MEDIA -> {
          String folder = layer.path("annotations").path(FOLDER_ANNOTATION).asText("");
          untar(blob, folder, files);
        }
        default -> {}
      }
    }
    if (moduleYaml == null) {
      throw new IOException(
          "artifact " + ref.repository() + "@" + digest + " has no module.yaml layer");
    }
    Artifact a =
        new Artifact(ref.repository() + ":" + ref.reference(), digest, moduleYaml, chart, files);
    byDigest.put(digest, a);
    return a;
  }

  /** A blob, checked against its digest. */
  public byte[] blob(Ref ref, String digest) throws IOException {
    byte[] b = get(ref, ref.base() + "/blobs/" + digest, "*/*", false).body();
    if (digest.startsWith("sha256:") && !digest.substring(7).equals(sha256(b))) {
      throw new IOException("blob " + digest + " does not match its digest");
    }
    return b;
  }

  static void untar(byte[] tgz, String folder, Map<String, byte[]> files) throws IOException {
    try (InputStream in = new GzipCompressorInputStream(new ByteArrayInputStream(tgz));
        TarArchiveInputStream tar = new TarArchiveInputStream(in)) {
      TarArchiveEntry e;
      while ((e = tar.getNextEntry()) != null) {
        if (!e.isFile()) {
          continue;
        }
        String name = Artifact.normalize(e.getName());
        if (name.contains("..")) {
          throw new IOException("unsafe path in artifact: " + name);
        }
        String path =
            folder.isEmpty() || name.startsWith(folder + "/") ? name : folder + "/" + name;
        files.put(path, tar.readAllBytes());
      }
    }
  }

  private HttpResponse<byte[]> get(Ref ref, String url, String accept, boolean head)
      throws IOException {
    for (int attempt = 0; attempt < 2; attempt++) {
      HttpRequest.Builder b =
          HttpRequest.newBuilder(URI.create(url))
              .timeout(Duration.ofSeconds(60))
              .header("Accept", accept);
      String token = tokens.get(ref.host() + "/" + ref.repository());
      if (token != null) {
        b.header("Authorization", "Bearer " + token);
      }
      b = head ? b.method("HEAD", HttpRequest.BodyPublishers.noBody()) : b.GET();
      HttpResponse<byte[]> res;
      try {
        res = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IOException("interrupted", e);
      }
      if (res.statusCode() == 401 && attempt == 0) {
        String challenge = res.headers().firstValue("WWW-Authenticate").orElse("");
        tokens.put(ref.host() + "/" + ref.repository(), anonymousToken(challenge, ref));
        continue;
      }
      if (res.statusCode() >= 300) {
        throw new IOException("GET " + url + ": " + res.statusCode());
      }
      return res;
    }
    throw new IOException("GET " + url + ": unauthorized");
  }

  private String anonymousToken(String challenge, Ref ref) throws IOException {
    Matcher realm = Pattern.compile("realm=\"([^\"]+)\"").matcher(challenge);
    Matcher service = Pattern.compile("service=\"([^\"]+)\"").matcher(challenge);
    if (!realm.find()) {
      throw new IOException("registry " + ref.host() + " asks for credentials SSP does not have");
    }
    String url =
        realm.group(1)
            + "?scope=repository:"
            + ref.repository()
            + ":pull"
            + (service.find() ? "&service=" + service.group(1) : "");
    try {
      HttpResponse<String> res =
          http.send(
              HttpRequest.newBuilder(URI.create(url)).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      JsonNode t = Serialization.jsonMapper().readTree(res.body());
      return t.has("token") ? t.get("token").asText() : t.path("access_token").asText();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted", e);
    }
  }

  static String sha256(byte[] b) {
    try {
      return java.util.HexFormat.of()
          .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
