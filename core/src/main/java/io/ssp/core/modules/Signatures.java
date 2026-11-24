package io.ssp.core.modules;

import com.fasterxml.jackson.databind.JsonNode;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ModuleTrust;
import io.ssp.api.modules.ModuleTrustSpec;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;

/**
 * Verifies a module artifact against {@link ModuleTrust} (plan architecture 07): its source must be
 * a trusted registry, and a cosign signature of its digest must verify with the source's key, or
 * with a certificate issued by the source's root to the source's identity (keyless). Sources marked
 * {@code insecureSkipVerify} (local development) accept unsigned artifacts.
 *
 * <p>Keyless signatures are verified completely ({@link Keyless}): the Rekor bundle's signed entry
 * timestamp, that the log entry is this signature, the Fulcio certificate chain at the logged time,
 * and the signer's subject and issuer.
 */
public class Signatures {
  static final String SIG_ANNOTATION = "dev.cosignproject.cosign/signature";
  static final String CERT_ANNOTATION = "dev.sigstore.cosign/certificate";
  static final String CHAIN_ANNOTATION = "dev.sigstore.cosign/chain";
  static final String BUNDLE_ANNOTATION = "dev.sigstore.cosign/bundle";
  static final String ISSUER_OID = "1.3.6.1.4.1.57264.1.8";
  static final String ISSUER_OID_V1 = "1.3.6.1.4.1.57264.1.1";

  private final KubernetesClient client;
  private final OciClient oci;

  public Signatures(KubernetesClient client, OciClient oci) {
    this.client = client;
    this.oci = oci;
  }

  /** The trusted source the reference belongs to, or null. */
  public ModuleTrustSpec.Source source(String ociReference) {
    for (ModuleTrust t : client.resources(ModuleTrust.class).list().getItems()) {
      for (ModuleTrustSpec.Source s : t.getSpec().sources) {
        if (ociReference.startsWith(s.registry)) {
          return s;
        }
      }
    }
    return null;
  }

  /** Throws unless the artifact at the digest is trusted. */
  public void verify(String ociReference, OciClient.Ref ref, String digest) throws IOException {
    ModuleTrustSpec.Source source = source(ociReference);
    if (source == null) {
      throw new IOException(ociReference + " is not from a trusted source (ModuleTrust)");
    }
    if (source.insecureSkipVerify) {
      return;
    }
    OciClient.Ref sigRef =
        new OciClient.Ref(ref.host(), ref.repository(), digest.replace(':', '-') + ".sig");
    JsonNode manifest;
    try {
      manifest = oci.manifest(sigRef);
    } catch (IOException e) {
      throw new IOException(
          "no signature for " + ociReference + "@" + digest + ": " + e.getMessage(), e);
    }
    for (JsonNode layer : manifest.path("layers")) {
      String sig = layer.path("annotations").path(SIG_ANNOTATION).asText(null);
      if (sig == null) {
        continue;
      }
      byte[] payload = oci.blob(sigRef, layer.path("digest").asText());
      JsonNode p = Serialization.jsonMapper().readTree(payload);
      if (!digest.equals(
          p.path("critical").path("image").path("docker-manifest-digest").asText())) {
        continue;
      }
      byte[] signature = Base64.getDecoder().decode(sig);
      if (source.key != null) {
        if (verifies(publicKey(secret(source.key)), payload, signature)) {
          return;
        }
      } else if (source.identity != null) {
        JsonNode ann = layer.path("annotations");
        String pem = ann.path(CERT_ANNOTATION).asText(null);
        if (pem == null) {
          continue;
        }
        X509Certificate leaf =
            Keyless.verify(
                new Keyless.Evidence(
                    payload,
                    signature,
                    pem,
                    ann.path(CHAIN_ANNOTATION).asText(null),
                    ann.path(BUNDLE_ANNOTATION).asText(null)),
                Keyless.chain(secret(source.identity.roots)),
                publicKey(secret(source.identity.rekor)));
        checkIdentity(leaf, source.identity);
        return;
      } else {
        throw new IOException(
            "trusted source " + source.registry + " has neither a key nor an identity");
      }
    }
    throw new IOException("no valid signature for " + ociReference + "@" + digest);
  }

  private String secret(ModuleTrustSpec.KeyRef ref) throws IOException {
    Secret s = client.secrets().inNamespace(ref.namespace).withName(ref.name).get();
    if (s == null || s.getData() == null || !s.getData().containsKey(ref.key)) {
      throw new IOException("key " + ref.namespace + "/" + ref.name + "/" + ref.key + " not found");
    }
    return new String(Base64.getDecoder().decode(s.getData().get(ref.key)), StandardCharsets.UTF_8);
  }

  static PublicKey publicKey(String pem) throws IOException {
    String b64 = pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
    byte[] der = Base64.getDecoder().decode(b64);
    for (String alg : List.of("EC", "RSA", "Ed25519")) {
      try {
        return KeyFactory.getInstance(alg).generatePublic(new X509EncodedKeySpec(der));
      } catch (java.security.GeneralSecurityException ignored) {
        // try the next algorithm
      }
    }
    throw new IOException("unsupported public key");
  }

  static X509Certificate certificate(String pem) throws IOException {
    try {
      return (X509Certificate)
          CertificateFactory.getInstance("X.509")
              .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      throw new IOException("bad certificate: " + e.getMessage(), e);
    }
  }

  static void checkIdentity(X509Certificate cert, ModuleTrustSpec.Identity identity)
      throws IOException {
    boolean subject = false;
    try {
      if (cert.getSubjectAlternativeNames() != null) {
        for (List<?> san : cert.getSubjectAlternativeNames()) {
          if (identity.subject.equals(String.valueOf(san.get(1)))) {
            subject = true;
          }
        }
      }
    } catch (java.security.cert.CertificateParsingException e) {
      throw new IOException(e);
    }
    String issuer = extension(cert, ISSUER_OID);
    if (issuer == null) {
      issuer = extension(cert, ISSUER_OID_V1);
    }
    if (!subject || issuer == null || !issuer.contains(identity.issuer)) {
      throw new IOException("signer is not " + identity.subject + " from " + identity.issuer);
    }
  }

  /** The text inside a certificate extension (DER-wrapped UTF8 or raw). */
  private static String extension(X509Certificate cert, String oid) {
    byte[] v = cert.getExtensionValue(oid);
    return v == null ? null : new String(v, StandardCharsets.UTF_8);
  }

  static boolean verifies(PublicKey key, byte[] payload, byte[] signature) {
    String alg =
        switch (key.getAlgorithm()) {
          case "EC" -> "SHA256withECDSA";
          case "RSA" -> "SHA256withRSA";
          default -> "Ed25519";
        };
    try {
      Signature s = Signature.getInstance(alg);
      s.initVerify(key);
      s.update(payload);
      return s.verify(signature);
    } catch (java.security.GeneralSecurityException e) {
      return false;
    }
  }
}
