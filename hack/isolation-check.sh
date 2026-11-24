#!/usr/bin/env bash
# Isolation between the stacks (plan week 18, SR-3), for CI: with both local hubs up, checks that
# they share no trust, credential or cluster. Exits non-zero on the first finding.
source "$(dirname "$0")/lib.sh"
need kubectl
np=kind-hub; pr=kind-pr-hub
k() { kubectl --context "$1" "${@:2}"; }
fail() { die "isolation: $*"; }

log "Separate trust: SPIRE roots, Fulcio CAs and timestamp authorities differ"
for s in spire-upstream-ca fulcio-ca tsa-signer; do
  a=$(k $np -n ssp-identity get secret $s -o jsonpath='{.data}' | sha256sum)
  b=$(k $pr -n ssp-identity get secret $s -o jsonpath='{.data}' | sha256sum)
  [[ $a != "$b" ]] || fail "$s is the same in both stacks"
done
[[ $(k $np -n flux-system get cm ssp-trust-roots -o jsonpath='{.data.SSP_TRUST_DOMAIN}') == np.ssp.internal ]] || fail "np trust domain"
[[ $(k $pr -n flux-system get cm ssp-trust-roots -o jsonpath='{.data.SSP_TRUST_DOMAIN}') == pr.ssp.internal ]] || fail "pr trust domain"

log "No shared clusters"
npc=$(k $np get managedclusters -o jsonpath='{.items[*].metadata.name}')
for c in $(k $pr get managedclusters -o jsonpath='{.items[*].metadata.name}'); do
  [[ " $npc " != *" $c "* ]] || fail "cluster $c is registered with both hubs"
done

log "No credential for the other stack"
for ctx in $np $pr; do
  other=$([[ $ctx == "$np" ]] && echo pr-hub || echo "hub-control-plane:6443")
  if k $ctx get secrets -A -o jsonpath='{range .items[*]}{.data}{"\n"}{end}' | base64 -d 2>/dev/null | grep -q "$other"; then
    fail "a Secret on $ctx mentions $other"
  fi
done

log "Production admits application kinds from Flux only"
k $pr get validatingadmissionpolicybinding ssp-production-flux-only >/dev/null || fail "policy missing on pr-hub"

log "Isolation holds"
