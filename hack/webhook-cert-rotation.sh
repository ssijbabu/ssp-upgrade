#!/usr/bin/env bash
# Plan week 7, day 32: renews the webhook's serving certificate now (as cert-manager does every
# 16 hours) while calling the webhook every 2 seconds, and checks that no call fails and that the
# controllers serve the new certificate. Takes about 7 minutes (the reload period is 5).
source "$(dirname "$0")/lib.sh"
need kubectl openssl
serial() { hub -n ssp-system get secret ssp-webhook-tls -o jsonpath='{.data.tls\.crt}' | base64 -d | openssl x509 -noout -serial; }
probe() {
  printf 'apiVersion: ssp.io/v1alpha1\nkind: KubernetesCluster\nmetadata: {name: e2e-dv-certprobe}\nspec: {type: local-small, team: e2e, environment: dv, version: v1.36.1}\n' \
    | hub apply --dry-run=server -f - 2>&1
}
old=$(serial)
log "Serving certificate $old; renewing it"
hub -n ssp-system patch certificate ssp-webhook --subresource=status --type=merge \
  -p '{"status":{"conditions":[{"type":"Issuing","status":"True","reason":"ManuallyTriggered","message":"rotation check","lastTransitionTime":"'"$(date -u +%FT%TZ)"'"}]}}' >/dev/null
ok=0; bad=0; end=$((SECONDS + 420))
while (( SECONDS < end )); do
  # The webhook refuses a cluster request from outside Git: that answer proves TLS works.
  if probe | grep -q "denied the request"; then ok=$((ok + 1)); else bad=$((bad + 1)); probe | head -2 >&2; fi
  sleep 2
done
new=$(serial)
[[ $new != "$old" ]] || die "the certificate was not renewed"
hub -n ssp-system port-forward svc/ssp-controllers 18443:443 >/dev/null 2>&1 & pf=$!
sleep 3
served=$(echo | openssl s_client -connect localhost:18443 2>/dev/null | openssl x509 -noout -serial)
kill $pf
log "Renewed to $new; webhook calls: $ok answered, $bad failed; the webhook serves $served"
[[ $bad -eq 0 && $served == "$new" ]] || die "rotation check failed"
