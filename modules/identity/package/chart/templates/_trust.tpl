{{- /*
The stack's trust domain: spec.config.trustDomain when a hub sets one, otherwise <stack>.ssp.internal
(np.ssp.internal, pr.ssp.internal). Each stack is its own trust domain (plan week 12): never shared
through the platform repository's Module config, which both hubs apply.
*/ -}}
{{- define "identity.trustDomain" -}}
{{- .Values.trustDomain | default (printf "%s.ssp.internal" (.Values.ssp.stack | default "np")) -}}
{{- end -}}
