#!/usr/bin/env bash
# Downloads the pinned clusteradm and clusterctl into ./bin. kind, kubectl, flux, docker and git
# are expected to be installed already.
source "$(dirname "$0")/lib.sh"

os=$(uname -s | tr '[:upper:]' '[:lower:]')
arch=$(uname -m); [[ $arch == x86_64 ]] && arch=amd64; [[ $arch == aarch64 ]] && arch=arm64
mkdir -p "$ROOT/bin"

if ! "$ROOT/bin/clusterctl" version 2>/dev/null | grep -q "${CAPI_VERSION#v}"; then
  log "clusterctl ${CAPI_VERSION}"
  curl -fsSL -o "$ROOT/bin/clusterctl" \
    "https://github.com/kubernetes-sigs/cluster-api/releases/download/${CAPI_VERSION}/clusterctl-${os}-${arch}"
  chmod +x "$ROOT/bin/clusterctl"
fi

if ! "$ROOT/bin/clusteradm" version 2>/dev/null | grep -q "${CLUSTERADM_VERSION}"; then
  log "clusteradm ${CLUSTERADM_VERSION}"
  tmp=$(mktemp -d)
  curl -fsSL "https://github.com/open-cluster-management-io/clusteradm/releases/download/${CLUSTERADM_VERSION}/clusteradm_${os}_${arch}.tar.gz" \
    | tar -xz -C "$tmp"
  mv "$tmp/clusteradm" "$ROOT/bin/clusteradm"
  rm -rf "$tmp"
fi

need kind kubectl flux docker git
log "tools ready in $ROOT/bin"
