{{/*
The standard parts of an SSP module (ADR-011). A module chart's templates/module.yaml is:
  {{ include "ssp-module.all" . }}
Values (see values.schema.json of a module):
  ssp.module, ssp.version, ssp.namespace, ssp.modules, ssp.userKeySecret, ssp.apiService, ssp.apiPort  (set by the module manager)
  image.repository, image.tag, replicas, resources, rbac.rules, rbac.namespaceRules, env, extraVolumes
*/}}

{{- define "ssp-module.name" -}}ssp-{{ .Values.ssp.module }}{{- end -}}

{{- define "ssp-module.labels" -}}
ssp.io/module: {{ .Values.ssp.module | quote }}
app.kubernetes.io/name: {{ include "ssp-module.name" . }}
app.kubernetes.io/version: {{ .Values.ssp.version | quote }}
app.kubernetes.io/managed-by: ssp-module-manager
{{- end -}}

{{- define "ssp-module.serviceaccount" -}}
apiVersion: v1
kind: ServiceAccount
metadata:
  name: ssp-module-{{ .Values.ssp.module }}
  namespace: {{ .Values.ssp.namespace }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
{{- end -}}

{{- define "ssp-module.rbac" -}}
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: ssp-module-{{ .Values.ssp.module }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
rules:
  # Every module reads core objects, writes its own status sections, and checks callers.
  - apiGroups: ["ssp.io"]
    resources: ["applications", "components", "workloads", "componentreleases", "releasebindings", "environments", "promotionpaths", "clustercomponenttypes", "clustertraits", "modules"]
    verbs: ["get", "list", "watch"]
  - apiGroups: ["ssp.io"]
    resources: ["components/status", "workloads/status", "applications/status", "environments/status"]
    verbs: ["get", "patch"]
  - apiGroups: [""]
    resources: ["events"]
    verbs: ["create", "patch"]
  - apiGroups: ["authentication.k8s.io"]
    resources: ["tokenreviews"]
    verbs: ["create"]
  - apiGroups: ["authorization.k8s.io"]
    resources: ["subjectaccessreviews"]
    verbs: ["create"]
  - apiGroups: ["coordination.k8s.io"]
    resources: ["leases"]
    verbs: ["get", "list", "watch", "create", "update", "patch"]
  - apiGroups: ["apiextensions.k8s.io"]
    resources: ["customresourcedefinitions"]
    verbs: ["get", "list", "watch"]
{{- with .Values.rbac.rules }}
{{ toYaml . | indent 2 }}
{{- end }}
{{- with .Values.ssp.groups }}
---
# Who may view the hub may view this module's kinds (its CRDs' groups, set by the module manager):
# aggregated into core's ssp-viewer.
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: ssp-module-{{ $.Values.ssp.module }}-viewer
  labels:
    {{- include "ssp-module.labels" $ | nindent 4 }}
    ssp.io/aggregate-to-viewer: "true"
rules:
  - apiGroups: {{ splitList "," . | toJson }}
    resources: ["*"]
    verbs: [get, list, watch]
{{- end }}
{{- with .Values.rbac.teamRules }}
---
# What an application's team may do with this module's kinds in app-<application> (bound there by
# SSP): aggregated into core's ssp-application-team.
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: ssp-module-{{ $.Values.ssp.module }}-application-team
  labels:
    {{- include "ssp-module.labels" $ | nindent 4 }}
    ssp.io/aggregate-to-application-team: "true"
rules:
{{ toYaml . | indent 2 }}
{{- end }}
{{- with .Values.rbac.applicationRules }}
---
# What application repositories may write of this module's kinds (Flux, as flux-application in
# app-<application>): aggregated into core's ssp-flux-application.
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: ssp-module-{{ $.Values.ssp.module }}-flux-application
  labels:
    {{- include "ssp-module.labels" $ | nindent 4 }}
    ssp.io/aggregate-to-flux-application: "true"
rules:
{{ toYaml . | indent 2 }}
{{- end }}
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata:
  name: ssp-module-{{ .Values.ssp.module }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
roleRef:
  apiGroup: rbac.authorization.k8s.io
  kind: ClusterRole
  name: ssp-module-{{ .Values.ssp.module }}
subjects:
  - kind: ServiceAccount
    name: ssp-module-{{ .Values.ssp.module }}
    namespace: {{ .Values.ssp.namespace }}
{{- end -}}

{{- define "ssp-module.deployment" -}}
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ include "ssp-module.name" . }}
  namespace: {{ .Values.ssp.namespace }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
spec:
  replicas: {{ .Values.replicas | default 1 }}
  selector:
    matchLabels:
      app.kubernetes.io/name: {{ include "ssp-module.name" . }}
  template:
    metadata:
      labels: {{- include "ssp-module.labels" . | nindent 8 }}
    spec:
      serviceAccountName: ssp-module-{{ .Values.ssp.module }}
      securityContext:
        # Module images need not declare a user (Quarkus' default base image runs as root): the
        # chart picks a non-root one, so runAsNonRoot holds for every module.
        runAsNonRoot: true
        runAsUser: {{ (.Values.securityContext | default dict).runAsUser | default 65532 }}
        runAsGroup: {{ (.Values.securityContext | default dict).runAsGroup | default 65532 }}
        seccompProfile:
          type: RuntimeDefault
      containers:
        - name: module
          image: "{{ .Values.image.repository }}:{{ .Values.image.tag | default .Values.ssp.version }}"
          imagePullPolicy: IfNotPresent
          ports:
            - name: http
              containerPort: 8080
          env:
            - name: SSP_MODULES
              value: {{ .Values.ssp.modules | quote }}
            - name: SSP_MODULE_NAMESPACE
              value: {{ .Values.ssp.namespace | quote }}
            - name: SSP_MODULE_SERVICE
              value: {{ include "ssp-module.name" . | quote }}
            - name: KUBERNETES_NAMESPACE
              valueFrom:
                fieldRef:
                  fieldPath: metadata.namespace
{{- range $k, $v := .Values.env }}
            - name: {{ $k }}
              value: {{ $v | quote }}
{{- end }}
          volumeMounts:
            - name: portal-user-key
              mountPath: /etc/ssp/portal-user-key
              readOnly: true
{{- with .Values.extraVolumeMounts }}
{{ toYaml . | indent 12 }}
{{- end }}
          readinessProbe:
            httpGet:
              path: /q/health/ready
              port: http
          livenessProbe:
            httpGet:
              path: /q/health/live
              port: http
            initialDelaySeconds: 30
          resources: {{- toYaml (.Values.resources | default (dict "requests" (dict "cpu" "50m" "memory" "192Mi") "limits" (dict "memory" "512Mi"))) | nindent 12 }}
          securityContext:
            allowPrivilegeEscalation: false
            capabilities:
              drop: ["ALL"]
      volumes:
        - name: portal-user-key
          secret:
            secretName: {{ .Values.ssp.userKeySecret | default "ssp-portal-user-signing" }}
            optional: true
{{- with .Values.extraVolumes }}
{{ toYaml . | indent 8 }}
{{- end }}
{{- end -}}

{{- define "ssp-module.service" -}}
apiVersion: v1
kind: Service
metadata:
  name: {{ include "ssp-module.name" . }}
  namespace: {{ .Values.ssp.namespace }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
spec:
  selector:
    app.kubernetes.io/name: {{ include "ssp-module.name" . }}
  ports:
    - name: http
      port: {{ .Values.ssp.apiPort | default 8080 }}
      targetPort: http
{{- end -}}

{{- define "ssp-module.networkpolicy" -}}
# Only core (render hooks, the module manager) and the portal backend reach the module (07 Security).
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: {{ include "ssp-module.name" . }}
  namespace: {{ .Values.ssp.namespace }}
  labels: {{- include "ssp-module.labels" . | nindent 4 }}
spec:
  podSelector:
    matchLabels:
      app.kubernetes.io/name: {{ include "ssp-module.name" . }}
  policyTypes: ["Ingress"]
  ingress:
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: ssp-system
        # The portal calls module APIs for the signed-in user (X-SSP-User).
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: ssp-module-portal
{{- range .Values.network.allowFrom }}
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: {{ . }}
{{- end }}
      ports:
        - port: http
{{- end -}}

{{- define "ssp-module.all" -}}
{{- if .Values.controller.enabled }}
{{ include "ssp-module.serviceaccount" . }}
---
{{ include "ssp-module.rbac" . }}
---
{{ include "ssp-module.deployment" . }}
---
{{ include "ssp-module.service" . }}
---
{{ include "ssp-module.networkpolicy" . }}
{{- end }}
{{- end -}}
