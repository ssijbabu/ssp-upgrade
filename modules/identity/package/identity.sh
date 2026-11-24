#!/usr/bin/env bash
# Identity on the local hub (plan week 11): the SPIRE server (root of the trust domain), Fulcio and
# a timestamp authority. See hack/manifests/identity.yaml.
#
# The local roots are made here once, with openssl, and kept as Secrets in ssp-identity on the hub:
#   spire-upstream-ca  signs the hub SPIRE server's CA
#   spire-agent-ca     OCM signs each cluster's ssp-spire add-on certificate with it (x509pop)
#   fulcio-ca          Fulcio's CA for code-signing certificates
#   tsa-signer         the timestamp authority's key and chain (its EKU must be critical, which
#                      cert-manager cannot do)
# Their public halves go into the ConfigMap flux-system/ssp-trust-roots, which Flux substitutes
# into the identity add-ons (fixtures/platform/identity). A real stack keeps these keys in Key
# Vault and commits the public roots to its platform repository instead.
source "$(dirname "$0")/lib.sh"
need kubectl openssl python3

ns=ssp-identity
hub create namespace "$ns" --dry-run=client -o yaml | hub apply -f - >/dev/null
hub apply --server-side -f "$ROOT/hack/manifests/spire-crds.yaml" >/dev/null

work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
ca() { # name, common name, extra -addext
  openssl req -x509 -new -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 365 \
    -keyout "$work/$1.key" -out "$work/$1.crt" -subj "/O=SSP/CN=$2" \
    -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" "${@:3}" 2>/dev/null
}
have() { hub -n "$ns" get secret "$1" >/dev/null 2>&1; }
tls_secret() { # name, cert, key, extra --from-file
  hub -n "$ns" create secret generic "$1" --from-file=tls.crt="$2" --from-file=tls.key="$3" "${@:4}" >/dev/null
}

if ! have spire-upstream-ca; then
  log "Making the SPIRE root for ${TRUST_DOMAIN}"
  ca spire-root "${TRUST_DOMAIN} root" -addext "subjectAltName=URI:spiffe://${TRUST_DOMAIN}"
  tls_secret spire-upstream-ca "$work/spire-root.crt" "$work/spire-root.key" --from-file=ca.crt="$work/spire-root.crt"
fi
if ! have spire-agent-ca; then
  log "Making the CA for cluster SPIRE servers' add-on certificates"
  # RSA in PKCS#1: OCM's add-on certificate signer does not take EC keys.
  openssl genrsa -traditional -out "$work/agent-ca.key" 3072 2>/dev/null
  openssl req -x509 -new -key "$work/agent-ca.key" -days 365 -out "$work/agent-ca.crt" \
    -subj "/O=SSP/CN=ssp-spire add-on CA" \
    -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" 2>/dev/null
  tls_secret spire-agent-ca "$work/agent-ca.crt" "$work/agent-ca.key" --from-file=ca.crt="$work/agent-ca.crt"
fi
if ! have fulcio-ca; then
  log "Making the Fulcio CA"
  ca fulcio "ssp-fulcio"
  tls_secret fulcio-ca "$work/fulcio.crt" "$work/fulcio.key"
fi
if ! have tsa-signer; then
  log "Making the timestamp authority's chain"
  ca tsa-root "ssp-timestamp root"
  openssl req -new -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout "$work/tsa.key" \
    -out "$work/tsa.csr" -subj "/O=SSP/CN=ssp-timestamp" 2>/dev/null
  openssl x509 -req -in "$work/tsa.csr" -CA "$work/tsa-root.crt" -CAkey "$work/tsa-root.key" \
    -CAcreateserial -days 365 -out "$work/tsa.crt" -extfile <(printf '%s\n' \
      "basicConstraints=critical,CA:FALSE" "keyUsage=critical,digitalSignature" \
      "extendedKeyUsage=critical,timeStamping") 2>/dev/null
  cat "$work/tsa.crt" "$work/tsa-root.crt" > "$work/chain.pem"
  hub -n "$ns" create secret generic tsa-signer --from-file=tls.key="$work/tsa.key" \
    --from-file=chain.pem="$work/chain.pem" >/dev/null
fi

log "Publishing the stack values and public trust roots to flux-system/ssp-trust-roots"
cert() { hub -n "$ns" get secret "$1" -o "jsonpath={.data.$2}" | base64 -d; }
cert spire-upstream-ca ca\\.crt > "$work/spire-root.pem"
cert fulcio-ca tls\\.crt > "$work/fulcio.pem"
cert tsa-signer chain\\.pem > "$work/tsa-chain.pem"
python3 - "$work" "$FULCIO_NODE_PORT" "$TSA_NODE_PORT" "$HUB_HOST" "$TRUST_DOMAIN" > "$work/roots.yaml" <<'PY'
import base64, json, re, ssl, subprocess, sys
work, fulcio_port, tsa_port, hub_host, trust_domain = sys.argv[1:]
def pems(path):
    text = open(path).read()
    return ["-----BEGIN CERTIFICATE-----" + p for p in text.split("-----BEGIN CERTIFICATE-----")[1:]]
def start(pem):
    out = subprocess.run(["openssl", "x509", "-noout", "-startdate", "-dateopt", "iso_8601"],
                         input=pem, capture_output=True, text=True, check=True).stdout
    return out.split("=", 1)[1].strip().replace(" ", "T")
def chain(path):
    return {"certificates": [{"rawBytes": base64.b64encode(ssl.PEM_cert_to_DER_cert(p)).decode()} for p in pems(path)]}
fulcio, tsa = f"{work}/fulcio.pem", f"{work}/tsa-chain.pem"
# The Sigstore trusted root that builds sign against: our Fulcio and timestamp authority, no logs.
trusted_root = {
    "mediaType": "application/vnd.dev.sigstore.trustedroot+json;version=0.1",
    "tlogs": [], "ctlogs": [],
    "certificateAuthorities": [{"subject": {"organization": "SSP", "commonName": "ssp-fulcio"},
                                "uri": f"http://{hub_host}:{fulcio_port}",
                                "certChain": chain(fulcio), "validFor": {"start": start(pems(fulcio)[0])}}],
    "timestampAuthorities": [{"subject": {"organization": "SSP", "commonName": "ssp-timestamp"},
                              "uri": f"http://{hub_host}:{tsa_port}/api/v1/timestamp",
                              "certChain": chain(tsa), "validFor": {"start": start(pems(tsa)[-1])}}],
}
b64 = lambda path: base64.b64encode(open(path, "rb").read()).decode()
data = {
    "SSP_SPIRE_BUNDLE_B64": b64(f"{work}/spire-root.pem"),
    "SSP_FULCIO_CHAIN_B64": b64(fulcio),
    "SSP_TSA_CHAIN_B64": b64(tsa),
    "SSP_TRUSTED_ROOT_B64": base64.b64encode(json.dumps(trusted_root).encode()).decode(),
    # The stack: where clusters reach the hub, and its trust domain (plan week 12).
    "SSP_HUB_HOST": hub_host,
    "SSP_TRUST_DOMAIN": trust_domain,
    "SSP_TRUST_DOMAIN_REGEX": re.escape(trust_domain),
}
print(json.dumps({"apiVersion": "v1", "kind": "ConfigMap",
                  "metadata": {"name": "ssp-trust-roots", "namespace": "flux-system"}, "data": data}))
PY
hub create namespace flux-system --dry-run=client -o yaml | hub apply -f - >/dev/null
hub apply -f "$work/roots.yaml" >/dev/null

log "SPIRE server, Fulcio and the timestamp authority"
sed -e "s|@SPIRE_VERSION@|${SPIRE_VERSION}|g" \
    -e "s|@SPIRE_CONTROLLER_MANAGER_VERSION@|${SPIRE_CONTROLLER_MANAGER_VERSION}|g" \
    -e "s|@FULCIO_VERSION@|${FULCIO_VERSION}|g" \
    -e "s|@TIMESTAMP_AUTHORITY_VERSION@|${TIMESTAMP_AUTHORITY_VERSION}|g" \
    -e "s|@TRUST_DOMAIN@|${TRUST_DOMAIN}|g" \
    -e "s|@SPIRE_NODE_PORT@|${SPIRE_NODE_PORT}|g" \
    -e "s|@FULCIO_NODE_PORT@|${FULCIO_NODE_PORT}|g" \
    -e "s|@TSA_NODE_PORT@|${TSA_NODE_PORT}|g" \
    "$ROOT/hack/manifests/identity.yaml" | hub apply -f - >/dev/null
hub -n "$ns" rollout status statefulset/spire-server --timeout=300s >/dev/null
hub -n "$ns" rollout status deploy/fulcio --timeout=300s >/dev/null
hub -n "$ns" rollout status deploy/timestamp --timeout=300s >/dev/null
log "Identity ready: trust domain ${TRUST_DOMAIN}"
