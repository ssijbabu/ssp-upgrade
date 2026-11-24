package io.ssp.core.modules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.fabric8.kubernetes.client.utils.Serialization;
import io.ssp.api.modules.ModuleTrustSpec;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.DERUTF8String;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class KeylessTest {
  static final String SUBJECT =
      "https://github.com/acme/autoscaling/.github/workflows/release.yaml@refs/heads/main";
  static final String ISSUER = "https://token.actions.githubusercontent.com";

  static KeyPair rootKey;
  static KeyPair interKey;
  static KeyPair rekorKey;
  static X509Certificate root;
  static X509Certificate inter;
  static Instant logged;

  @BeforeAll
  static void ca() throws Exception {
    rootKey = ec();
    interKey = ec();
    rekorKey = ec();
    Instant now = Instant.now();
    root =
        ca(
            "CN=test-fulcio-root",
            rootKey,
            "CN=test-fulcio-root",
            rootKey.getPrivate(),
            now.minus(365, ChronoUnit.DAYS),
            now.plus(365, ChronoUnit.DAYS));
    inter =
        ca(
            "CN=test-fulcio-intermediate",
            interKey,
            "CN=test-fulcio-root",
            rootKey.getPrivate(),
            now.minus(300, ChronoUnit.DAYS),
            now.plus(300, ChronoUnit.DAYS));
    // Like Fulcio: the leaf lived ten minutes, a day ago; the log recorded the signature inside
    // that window.
    logged = now.minus(1, ChronoUnit.DAYS);
  }

  @Test
  void acceptsAFullyVerifiedSignature() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged);
    X509Certificate leaf = Keyless.verify(c.evidence(), List.of(root), rekorKey.getPublic());
    Signatures.checkIdentity(leaf, identity());
    assertThat(leaf.getNotAfter()).isBefore(new Date());
  }

  @Test
  void rejectsAForgedLogTimestamp() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged);
    KeyPair other = ec();
    assertThatThrownBy(() -> Keyless.verify(c.evidence(), List.of(root), other.getPublic()))
        .hasMessageContaining("signed entry timestamp");
  }

  @Test
  void rejectsAMissingBundle() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged);
    var e = c.evidence();
    var noBundle =
        new Keyless.Evidence(e.payload(), e.signature(), e.certificatePem(), e.chainPem(), null);
    assertThatThrownBy(() -> Keyless.verify(noBundle, List.of(root), rekorKey.getPublic()))
        .hasMessageContaining("Rekor bundle");
  }

  @Test
  void rejectsAnEntryForAnotherPayload() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged);
    var e = c.evidence();
    var swapped =
        new Keyless.Evidence(
            "{\"other\":true}".getBytes(StandardCharsets.UTF_8),
            e.signature(),
            e.certificatePem(),
            e.chainPem(),
            e.bundleJson());
    assertThatThrownBy(() -> Keyless.verify(swapped, List.of(root), rekorKey.getPublic()))
        .hasMessageContaining("another payload");
  }

  @Test
  void rejectsACertificateFromAnotherCa() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged);
    KeyPair otherRootKey = ec();
    X509Certificate otherRoot =
        ca(
            "CN=other",
            otherRootKey,
            "CN=other",
            otherRootKey.getPrivate(),
            Instant.now().minus(10, ChronoUnit.DAYS),
            Instant.now().plus(10, ChronoUnit.DAYS));
    assertThatThrownBy(() -> Keyless.verify(c.evidence(), List.of(otherRoot), rekorKey.getPublic()))
        .hasMessageContaining("does not chain");
  }

  @Test
  void rejectsASignatureLoggedOutsideTheCertificateLifetime() throws Exception {
    Case c = new Case(SUBJECT, ISSUER, logged, logged.plus(1, ChronoUnit.HOURS));
    assertThatThrownBy(() -> Keyless.verify(c.evidence(), List.of(root), rekorKey.getPublic()))
        .hasMessageContaining("does not chain");
  }

  @Test
  void rejectsAnotherSigner() throws Exception {
    Case c =
        new Case(
            "https://github.com/evil/repo/.github/workflows/x.yaml@refs/heads/main",
            ISSUER,
            logged);
    X509Certificate leaf = Keyless.verify(c.evidence(), List.of(root), rekorKey.getPublic());
    assertThatThrownBy(() -> Signatures.checkIdentity(leaf, identity()))
        .hasMessageContaining("signer is not");
  }

  @Test
  void canonicalJsonSortsKeys() throws Exception {
    var n = Serialization.jsonMapper().readTree("{\"b\":1,\"a\":{\"d\":\"x\",\"c\":[2,1]}}");
    assertThat(new String(Keyless.canonical(n), StandardCharsets.UTF_8))
        .isEqualTo("{\"a\":{\"c\":[2,1],\"d\":\"x\"},\"b\":1}");
  }

  static ModuleTrustSpec.Identity identity() {
    var id = new ModuleTrustSpec.Identity();
    id.subject = SUBJECT;
    id.issuer = ISSUER;
    return id;
  }

  /** One signed module manifest with its certificate, chain and Rekor bundle. */
  static final class Case {
    final byte[] payload =
        "{\"critical\":{\"image\":{\"docker-manifest-digest\":\"sha256:abc\"}}}"
            .getBytes(StandardCharsets.UTF_8);
    final byte[] signature;
    final String leafPem;
    final String chainPem;
    final String bundle;

    Case(String subject, String issuer, Instant issued) throws Exception {
      this(subject, issuer, issued, issued.plus(2, ChronoUnit.MINUTES));
    }

    Case(String subject, String issuer, Instant issued, Instant integrated) throws Exception {
      KeyPair leafKey = ec();
      X509Certificate leaf = leaf(subject, issuer, leafKey, issued);
      signature = sign(leafKey.getPrivate(), payload);
      leafPem = pem(leaf);
      chainPem = pem(inter) + pem(root);
      ObjectNode body = Keyless.entryBody(payload, signature, leafPem);
      ObjectNode p = Serialization.jsonMapper().createObjectNode();
      p.put(
          "body",
          Base64.getEncoder().encodeToString(Serialization.jsonMapper().writeValueAsBytes(body)));
      p.put("integratedTime", integrated.getEpochSecond());
      p.put("logIndex", 42);
      p.put("logID", "c0d23d6ad406973f9559f3ba2d1ca01f84147d8ffc5b8445c224f98b9591801d");
      ObjectNode b = Serialization.jsonMapper().createObjectNode();
      b.put(
          "SignedEntryTimestamp",
          Base64.getEncoder().encodeToString(sign(rekorKey.getPrivate(), Keyless.canonical(p))));
      b.set("Payload", p);
      bundle = Serialization.jsonMapper().writeValueAsString(b);
    }

    Keyless.Evidence evidence() {
      return new Keyless.Evidence(payload, signature, leafPem, chainPem, bundle);
    }
  }

  static KeyPair ec() throws Exception {
    KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
    g.initialize(new ECGenParameterSpec("secp256r1"));
    return g.generateKeyPair();
  }

  static byte[] sign(PrivateKey key, byte[] data) throws Exception {
    Signature s = Signature.getInstance("SHA256withECDSA");
    s.initSign(key);
    s.update(data);
    return s.sign();
  }

  static X509Certificate ca(
      String dn, KeyPair key, String issuerDn, PrivateKey issuerKey, Instant from, Instant to)
      throws Exception {
    var b =
        new JcaX509v3CertificateBuilder(
            new X500Name(issuerDn),
            BigInteger.valueOf(System.nanoTime()),
            Date.from(from),
            Date.from(to),
            new X500Name(dn),
            key.getPublic());
    b.addExtension(Extension.basicConstraints, true, new BasicConstraints(true));
    b.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign | KeyUsage.cRLSign));
    return new JcaX509CertificateConverter()
        .getCertificate(b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(issuerKey)));
  }

  static X509Certificate leaf(String subject, String issuer, KeyPair key, Instant from)
      throws Exception {
    var b =
        new JcaX509v3CertificateBuilder(
            new X500Name("CN=test-fulcio-intermediate"),
            BigInteger.valueOf(System.nanoTime()),
            Date.from(from),
            Date.from(from.plus(10, ChronoUnit.MINUTES)),
            new X500Name(""),
            key.getPublic());
    b.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.digitalSignature));
    b.addExtension(
        Extension.subjectAlternativeName,
        true,
        new GeneralNames(new GeneralName(GeneralName.uniformResourceIdentifier, subject)));
    b.addExtension(
        new ASN1ObjectIdentifier("1.3.6.1.4.1.57264.1.8"), false, new DERUTF8String(issuer));
    return new JcaX509CertificateConverter()
        .getCertificate(
            b.build(new JcaContentSignerBuilder("SHA256withECDSA").build(interKey.getPrivate())));
  }

  static String pem(Object o) throws Exception {
    StringWriter w = new StringWriter();
    try (JcaPEMWriter p = new JcaPEMWriter(w)) {
      p.writeObject(o);
    }
    return w.toString();
  }
}
