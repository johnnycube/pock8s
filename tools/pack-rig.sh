#!/usr/bin/env bash
# The rig of the packs' live tests (M6-3): a throwaway k3d cluster with Flux's default controllers, a registry that
# serves the test's sources as OCI artifacts, and a git server in the cluster (namespace pock8s-it-git) that serves one
# repository over HTTP. Needs k3d, docker, kubectl, flux and helm; the git server's pod installs git from Alpine's
# package mirror when it starts.
#
#   tools/pack-rig.sh up <dir>     creates the cluster, installs Flux, pushes the sources, prints the test's environment
#   tools/pack-rig.sh down <dir>   deletes the cluster and its registry
#
# <dir> holds the cluster's kubeconfig and nothing else of yours: the script never reads or changes your default
# kubeconfig or context. POCK8S_RIG_CLUSTER names the cluster (default pock8s-packs), POCK8S_RIG_REGISTRY_PORT the
# registry's port on 127.0.0.1 (default 5050).
set -euo pipefail

cmd=${1:?usage: tools/pack-rig.sh up|down <dir>}
dir=${2:?usage: tools/pack-rig.sh up|down <dir>}
name=${POCK8S_RIG_CLUSTER:-pock8s-packs}
port=${POCK8S_RIG_REGISTRY_PORT:-5050}
mkdir -p "$dir"
dir=$(cd "$dir" && pwd)
kubeconfig=$dir/kubeconfig
context=k3d-$name
export KUBECONFIG=$kubeconfig

case $cmd in
up)
  k3d cluster create "$name" --servers 1 --agents 0 --no-lb --servers-memory 3g \
    --registry-create "$name-registry:127.0.0.1:$port" \
    --k3s-arg '--disable=traefik@server:0' --k3s-arg '--disable=metrics-server@server:0' \
    --kubeconfig-update-default=false --kubeconfig-switch-context=false --wait
  k3d kubeconfig get "$name" >"$kubeconfig"
  flux install --kubeconfig "$kubeconfig" --context "$context"

  # The sources: a ConfigMap as a kustomize artifact, and a chart of one ConfigMap. And a Deployment that never becomes
  # ready, as an artifact and as a chart: a Kustomization or HelmRelease that waits for it stays progressing.
  work=$(mktemp -d -p "$dir")
  trap 'rm -rf "$work"' EXIT
  mkdir -p "$work/manifests" "$work/slow" "$work/chart/pock8s-it-demo/templates" "$work/chart/pock8s-it-slow/templates"
  cat >"$work/slow/deployment.yaml" <<'EOF'
apiVersion: apps/v1
kind: Deployment
metadata:
  name: pock8s-it-slow
spec:
  selector: {matchLabels: {app: pock8s-it-slow}}
  template:
    metadata: {labels: {app: pock8s-it-slow}}
    spec:
      containers:
        - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
EOF
  # The chart's Deployment is named after its release, so it never meets the Kustomization's in the same namespace.
  cat >"$work/chart/pock8s-it-slow/templates/deployment.yaml" <<'EOF'
apiVersion: apps/v1
kind: Deployment
metadata:
  name: {{ .Release.Name }}-slow
spec:
  selector: {matchLabels: {app: {{ .Release.Name }}-slow}}
  template:
    metadata: {labels: {app: {{ .Release.Name }}-slow}}
    spec:
      containers:
        - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
EOF
  cat >"$work/chart/pock8s-it-slow/Chart.yaml" <<'EOF'
apiVersion: v2
name: pock8s-it-slow
version: 0.1.0
EOF
  cat >"$work/manifests/configmap.yaml" <<'EOF'
apiVersion: v1
kind: ConfigMap
metadata:
  name: pock8s-it-demo
data:
  greeting: hello
EOF
  cat >"$work/chart/pock8s-it-demo/Chart.yaml" <<'EOF'
apiVersion: v2
name: pock8s-it-demo
version: 0.1.0
EOF
  cat >"$work/chart/pock8s-it-demo/templates/configmap.yaml" <<'EOF'
apiVersion: v1
kind: ConfigMap
metadata:
  name: {{ .Release.Name }}-demo
data:
  greeting: hello
EOF
  flux push artifact "oci://127.0.0.1:$port/pock8s-it/manifests:v1" --path="$work/manifests" --source=local --revision=v1
  flux push artifact "oci://127.0.0.1:$port/pock8s-it/slow:v1" --path="$work/slow" --source=local --revision=v1
  # helm with folders of its own, so your helm setup is neither read nor changed.
  for chart in pock8s-it-demo pock8s-it-slow; do
    HELM_CONFIG_HOME=$work/helm HELM_CACHE_HOME=$work/helm HELM_DATA_HOME=$work/helm \
      helm package "$work/chart/$chart" -d "$work/chart" >/dev/null
    HELM_CONFIG_HOME=$work/helm HELM_CACHE_HOME=$work/helm HELM_DATA_HOME=$work/helm \
      helm push "$work/chart/$chart-0.1.0.tgz" "oci://127.0.0.1:$port/pock8s-it/charts" --plain-http
  done

  # The git server: git's http-backend behind busybox's httpd, with one repository of one ConfigMap on branch main.
  kubectl --kubeconfig "$kubeconfig" --context "$context" apply -f - <<'EOF'
apiVersion: v1
kind: Namespace
metadata: {name: pock8s-it-git}
---
apiVersion: v1
kind: ConfigMap
metadata: {name: git, namespace: pock8s-it-git}
data:
  serve.sh: |
    set -eu
    apk add --no-cache git git-daemon busybox-extras >/dev/null
    mkdir -p /srv/www/cgi-bin /srv/git /tmp/work
    printf '#!/bin/sh\nexport GIT_PROJECT_ROOT=/srv/git GIT_HTTP_EXPORT_ALL=1\nexec /usr/libexec/git-core/git-http-backend\n' \
      >/srv/www/cgi-bin/git
    chmod +x /srv/www/cgi-bin/git
    cd /tmp/work
    git init -q -b main .
    printf 'apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: pock8s-it-git\ndata:\n  greeting: hello\n' >configmap.yaml
    git add . && git -c user.name=pock8s-it -c user.email=pock8s-it@invalid commit -qm demo
    git clone -q --bare /tmp/work /srv/git/demo.git
    touch /tmp/ready
    exec busybox-extras httpd -f -p 8080 -h /srv/www
---
apiVersion: apps/v1
kind: Deployment
metadata: {name: git, namespace: pock8s-it-git}
spec:
  selector: {matchLabels: {app: git}}
  template:
    metadata: {labels: {app: git}}
    spec:
      containers:
        - name: git
          image: alpine:3.22
          command: [sh, /serve/serve.sh]
          ports: [{containerPort: 8080}]
          readinessProbe: {exec: {command: [test, -f, /tmp/ready]}, periodSeconds: 2}
          volumeMounts: [{name: serve, mountPath: /serve}]
      volumes: [{name: serve, configMap: {name: git}}]
---
apiVersion: v1
kind: Service
metadata: {name: git, namespace: pock8s-it-git}
spec:
  selector: {app: git}
  ports: [{port: 80, targetPort: 8080}]
EOF
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n pock8s-it-git rollout status deployment/git --timeout=300s

  echo
  echo "POCK8S_IT_KUBECONFIG=$kubeconfig POCK8S_IT_FLUX_CONTEXT=$context POCK8S_IT_FLUX_REGISTRY=$name-registry:5000" \
    "POCK8S_IT_FLUX_GIT=http://git.pock8s-it-git.svc.cluster.local/cgi-bin/git/demo.git"
  ;;
down)
  k3d cluster delete "$name"
  k3d registry delete "k3d-$name-registry" 2>/dev/null || k3d registry delete "$name-registry" 2>/dev/null || true
  rm -f "$kubeconfig"
  ;;
*)
  echo "usage: tools/pack-rig.sh up|down <dir>" >&2
  exit 2
  ;;
esac
