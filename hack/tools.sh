#!/usr/bin/env bash
# Downloads the pinned clusteradm, clusterctl, oras and cosign into ./bin. kind, kubectl, flux, docker and git
# are expected to be installed already.
source "$(dirname "$0")/lib.sh"

os=$(uname -s | tr '[:upper:]' '[:lower:]')
arch=$(uname -m); [[ $arch == x86_64 ]] && arch=amd64; [[ $arch == aarch64 ]] && arch=arm64
mkdir -p "$ROOT/bin"

if ! "$ROOT/bin/clusterctl" version 2>/dev/null | grep -q "${CAPI_VERSION#v}"; then
  log "clusterctl ${CAPI_VERSION}"
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 3 -o "$ROOT/bin/clusterctl" \
    "https://github.com/kubernetes-sigs/cluster-api/releases/download/${CAPI_VERSION}/clusterctl-${os}-${arch}"
  chmod +x "$ROOT/bin/clusterctl"
fi

if ! "$ROOT/bin/clusteradm" version 2>/dev/null | grep -q "${CLUSTERADM_VERSION}"; then
  log "clusteradm ${CLUSTERADM_VERSION}"
  tmp=$(mktemp -d)
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 3 "https://github.com/open-cluster-management-io/clusteradm/releases/download/${CLUSTERADM_VERSION}/clusteradm_${os}_${arch}.tar.gz" \
    | tar -xz -C "$tmp"
  mv "$tmp/clusteradm" "$ROOT/bin/clusteradm"
  rm -rf "$tmp"
fi

# Module packages: oras pushes them, cosign signs them (hack/publish-modules.sh).
if ! "$ROOT/bin/oras" version 2>/dev/null | grep -q "${ORAS_VERSION#v}"; then
  log "oras ${ORAS_VERSION}"
  tmp=$(mktemp -d)
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 3 "https://github.com/oras-project/oras/releases/download/${ORAS_VERSION}/oras_${ORAS_VERSION#v}_${os}_${arch}.tar.gz" \
    | tar -xz -C "$tmp"
  mv "$tmp/oras" "$ROOT/bin/oras"
  rm -rf "$tmp"
fi
if ! "$ROOT/bin/cosign" version 2>/dev/null | grep -q "${COSIGN_VERSION#v}"; then
  log "cosign ${COSIGN_VERSION}"
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 3 -o "$ROOT/bin/cosign" \
    "https://github.com/sigstore/cosign/releases/download/${COSIGN_VERSION}/cosign-${os}-${arch}"
  chmod +x "$ROOT/bin/cosign"
fi

need kind kubectl flux docker git
log "tools ready in $ROOT/bin"
