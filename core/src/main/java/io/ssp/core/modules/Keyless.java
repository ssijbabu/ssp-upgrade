package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.CertPath;
import java.security.cert.CertPathValidator;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Keyless (Fulcio and Rekor) verification of a cosign signature (plan architecture 07). A signature
 * is accepted when:
 *
 * <ol>
 *   <li>its Rekor bundle's signed entry timestamp verifies with the log's public key;
 *   <li>the logged entry is this signature over this payload, with this certificate;
 *   <li>the certificate chains to a trusted Fulcio root, at the time the log recorded the entry
 *       (Fulcio certificates live ten minutes, so "now" would always fail);
 *   <li>the certificate names the expected subject and OIDC issuer (checked by the caller).
 * </ol>
 */
public final class Keyless {
  private Keyless() {}

  /** What the cosign signature layer carries. */
  public record Evidence(
      byte[] payload,
      byte[] signature,
      String certificatePem,
      String chainPem,
      String bundleJson) {}

  /** The leaf certificate, once everything verified; throws otherwise. */
  public static X509Certificate verify(Evidence e, List<X509Certificate> roots, PublicKey rekor)
      throws IOException {
    if (e.bundleJson() == null) {
      throw new IOException("keyless signature without a Rekor bundle");
    }
    JsonNode bundle = Serialization.jsonMapper().readTree(e.bundleJson());
    JsonNode payload = bundle.path("Payload");
    byte[] set = Base64.getDecoder().decode(bundle.path("SignedEntryTimestamp").asText());
    if (!Signatures.verifies(rekor, canonical(payload), set)) {
      throw new IOException("the Rekor signed entry timestamp does not verify");
    }
    X509Certificate leaf = Signatures.certificate(e.certificatePem());
    checkEntry(payload, e, leaf);
    Date when = new Date(payload.path("integratedTime").asLong() * 1000);
    checkChain(leaf, chain(e.chainPem()), roots, when);
    if (!Signatures.verifies(leaf.getPublicKey(), e.payload(), e.signature())) {
      throw new IOException("the signature does not verify with the certificate");
    }
    return leaf;
  }

  /**
   * The logged hashedrekord entry must be this signature, over this payload, with this certificate.
   */
  static void checkEntry(JsonNode payload, Evidence e, X509Certificate leaf) throws IOException {
    JsonNode body =
        Serialization.jsonMapper()
            .readTree(Base64.getDecoder().decode(payload.path("body").asText()));
    JsonNode spec = body.path("spec");
    String sig = spec.path("signature").path("content").asText();
    String hash = spec.path("data").path("hash").path("value").asText();
    String cert = spec.path("signature").path("publicKey").path("content").asText();
    if (!Base64.getEncoder().encodeToString(e.signature()).equals(sig)) {
      throw new IOException("the Rekor entry is for another signature");
    }
    if (!sha256(e.payload()).equals(hash)) {
      throw new IOException("the Rekor entry is for another payload");
    }
    String loggedPem = new String(Base64.getDecoder().decode(cert), StandardCharsets.UTF_8);
    try {
      if (!Signatures.certificate(loggedPem).equals(leaf)) {
        throw new IOException("the Rekor entry is for another certificate");
      }
    } catch (IOException ex) {
      throw new IOException("the Rekor entry is for another certificate", ex);
    }
  }

  static void checkChain(
      X509Certificate leaf,
      List<X509Certificate> intermediates,
      List<X509Certificate> roots,
      Date when)
      throws IOException {
    try {
      CertificateFactory cf = CertificateFactory.getInstance("X.509");
      List<X509Certificate> path = new ArrayList<>();
      path.add(leaf);
      for (X509Certificate c : intermediates) {
        if (!roots.contains(c)) {
          path.add(c);
        }
      }
      CertPath cp = cf.generateCertPath(path);
      Set<TrustAnchor> anchors = new HashSet<>();
      for (X509Certificate r : roots) {
        anchors.add(new TrustAnchor(r, null));
      }
      PKIXParameters params = new PKIXParameters(anchors);
      params.setRevocationEnabled(false);
      params.setDate(when);
      CertPathValidator.getInstance("PKIX").validate(cp, params);
    } catch (java.security.GeneralSecurityException ex) {
      throw new IOException(
          "the certificate does not chain to a trusted Fulcio root at "
              + when
              + ": "
              + ex.getMessage(),
          ex);
    }
  }

  /** Every certificate in a PEM bundle. */
  public static List<X509Certificate> chain(String pem) throws IOException {
    List<X509Certificate> out = new ArrayList<>();
    if (pem == null || pem.isBlank()) {
      return out;
    }
    try {
      for (var c :
          CertificateFactory.getInstance("X.509")
              .generateCertificates(
                  new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8)))) {
        out.add((X509Certificate) c);
      }
    } catch (java.security.GeneralSecurityException ex) {
      throw new IOException("bad certificate bundle: " + ex.getMessage(), ex);
    }
    return out;
  }

  /**
   * RFC 8785-style canonical JSON of the bundle payload (sorted keys, no spaces), as Rekor signs
   * it.
   */
  static byte[] canonical(JsonNode node) {
    return canonicalString(node).getBytes(StandardCharsets.UTF_8);
  }

  private static String canonicalString(JsonNode node) {
    if (node.isObject()) {
      TreeMap<String, JsonNode> sorted = new TreeMap<>();
      node.fields().forEachRemaining(f -> sorted.put(f.getKey(), f.getValue()));
      StringBuilder sb = new StringBuilder("{");
      for (var f : sorted.entrySet()) {
        if (sb.length() > 1) {
          sb.append(',');
        }
        sb.append(Serialization.jsonMapper().getNodeFactory().textNode(f.getKey()))
            .append(':')
            .append(canonicalString(f.getValue()));
      }
      return sb.append('}').toString();
    }
    if (node.isArray()) {
      StringBuilder sb = new StringBuilder("[");
      for (JsonNode n : node) {
        if (sb.length() > 1) {
          sb.append(',');
        }
        sb.append(canonicalString(n));
      }
      return sb.append(']').toString();
    }
    return node.toString();
  }

  static String sha256(byte[] b) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A hashedrekord entry body for a signature (tests build bundles with it). */
  static ObjectNode entryBody(byte[] payload, byte[] signature, String certificatePem) {
    ObjectNode body = Serialization.jsonMapper().createObjectNode();
    body.put("apiVersion", "0.0.1").put("kind", "hashedrekord");
    ObjectNode spec = body.putObject("spec");
    ObjectNode sig = spec.putObject("signature");
    sig.put("content", Base64.getEncoder().encodeToString(signature));
    sig.putObject("publicKey")
        .put(
            "content",
            Base64.getEncoder().encodeToString(certificatePem.getBytes(StandardCharsets.UTF_8)));
    spec.putObject("data")
        .putObject("hash")
        .put("algorithm", "sha256")
        .put("value", sha256(payload));
    return body;
  }
}
