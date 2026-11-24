package io.ssp.api.modules;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import io.fabric8.generator.annotation.Required;
import java.util.ArrayList;
import java.util.List;

/** Trusted module sources and privileged modules for this hub (plan architecture 07). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ModuleTrustSpec {
  public List<Source> sources = new ArrayList<>();

  @JsonPropertyDescription("Modules allowed to have the privileged rules their definition lists.")
  public List<String> privileged = new ArrayList<>();

  @JsonPropertyDescription(
      "Production: only versions that ran on np (annotation ssp.io/verified-on-np on the Module).")
  public boolean requireNpAttestation;

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Source {
    @Required
    @JsonPropertyDescription("OCI prefix, for example oci://registry.ssp.internal/ssp-modules/.")
    public String registry;

    @JsonPropertyDescription("Public key (PEM) in a Secret: name/namespace/key.")
    public KeyRef key;

    @JsonPropertyDescription("Keyless signer: certificate identity and OIDC issuer.")
    public Identity identity;

    @JsonPropertyDescription("Local development only: accept unsigned artifacts from this source.")
    public boolean insecureSkipVerify;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class KeyRef {
    @Required public String name;
    @Required public String namespace;
    public String key = "cosign.pub";
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static class Identity {
    @Required public String subject;
    @Required public String issuer;

    @JsonPropertyDescription(
        "Secret with the Fulcio root and intermediate certificates (PEM, key fulcio.pem).")
    @Required
    public KeyRef roots;

    @JsonPropertyDescription(
        "Secret with the Rekor transparency log's public key (PEM, key rekor.pub).")
    @Required
    public KeyRef rekor;
  }
}
