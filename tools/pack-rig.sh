#!/usr/bin/env bash
# The rig of the packs' live tests: a throwaway k3d cluster with the operators of the packs asked for.
#
# - flux: Flux's default controllers, a registry that serves the test's sources as OCI artifacts, and a git server in the
#   cluster (namespace pock8s-it-git) that serves its repositories over HTTP. Needs flux and helm; the git server's pod
#   installs git from Alpine's package mirror when it starts.
# - cert-manager: cert-manager's release manifest from its GitHub release (POCK8S_RIG_CERT_MANAGER_VERSION, default
#   v1.22.0), and its webhook awaited until it admits an issuer (a server-side dry run).
# - cloudnative-pg: CloudNativePG's release manifest from its GitHub release (POCK8S_RIG_CNPG_VERSION, default 1.31.0),
#   applied server-side as its CRDs are too large for a client-side apply, after the VolumeSnapshot CRDs of
#   external-snapshotter (POCK8S_RIG_SNAPSHOT_CRDS_VERSION, default v8.7.1; CRDs only, no snapshot controller, so a volume
#   snapshot backup is admitted and never ends), its webhook awaited until it admits a cluster, and an S3 store for
#   backups in the cluster (namespace pock8s-it-store): Versity's S3 gateway on a POSIX folder with one bucket, `backups`,
#   and fixed test keys (access key pock8s-it, secret key pock8s-it-store-key) that guard nothing but the test's backups.
#   With cert-manager in the same rig, the Barman Cloud plugin as well (POCK8S_RIG_BARMAN_CLOUD_VERSION, default v0.16.0),
#   from its GitHub release.
# - argo-cd: Argo CD's core install from its repository (POCK8S_RIG_ARGO_CD_VERSION, default v3.6.7) in the namespace
#   argocd, and the git server, whose repository argo.git has a folder for each state of an Application (healthy,
#   degraded, progressing, suspended, suspended-refused, invalid). POCK8S_RIG_ARGO_CD_PROGRESSIVE=1 turns on the
#   ApplicationSet controller's progressive syncs (RollingSync), which Argo CD leaves off by default. LiveArgoCdPackTest
#   makes every state of the pack's fixtures on this rig, and records them again with POCK8S_IT_ARGO_CD_RECORD.
# - cilium: the CRDs of the Cilium pack's kinds from Cilium's repository at a release tag (POCK8S_RIG_CILIUM_VERSION,
#   default v1.20.6), applied server-side as two of them are too large for a client-side apply, and nothing else of
#   Cilium: no agent, no operator, the cluster keeps k3s's own network. LiveCiliumFixturesTest has the API server check
#   the pack's fixtures against them.
#
#   tools/pack-rig.sh up <dir>     creates the cluster, installs the operators, prints the tests' environment
#   tools/pack-rig.sh down <dir>   deletes the cluster and its registry
#
# Needs k3d, docker and kubectl. <dir> holds the cluster's kubeconfig and nothing else of yours: the script never reads or
# changes your default kubeconfig or context. POCK8S_RIG_CLUSTER names the cluster (default pock8s-packs; it must start with
# pock8s-, as the live tests take no other, and `down` deletes it),
# POCK8S_RIG_REGISTRY_PORT the registry's port on 127.0.0.1 (default 5050), POCK8S_RIG_PACKS the operators, separated by
# spaces or commas (default flux); they are installed in the order flux, cert-manager, cloudnative-pg, argo-cd, cilium.
set -euo pipefail

cmd=${1:?usage: tools/pack-rig.sh up|down <dir>}
dir=${2:?usage: tools/pack-rig.sh up|down <dir>}
name=${POCK8S_RIG_CLUSTER:-pock8s-packs}
if ! [[ $name =~ ^pock8s-[a-z0-9]([-a-z0-9]*[a-z0-9])?$ ]]; then
  echo "refused: POCK8S_RIG_CLUSTER must start with pock8s-, the name of a throwaway cluster" >&2
  exit 2
fi
port=${POCK8S_RIG_REGISTRY_PORT:-5050}
packs=${POCK8S_RIG_PACKS:-flux}
packs=${packs//,/ }
cert_manager_version=${POCK8S_RIG_CERT_MANAGER_VERSION:-v1.22.0}
cnpg_version=${POCK8S_RIG_CNPG_VERSION:-1.31.0}
barman_cloud_version=${POCK8S_RIG_BARMAN_CLOUD_VERSION:-v0.16.0}
snapshot_crds_version=${POCK8S_RIG_SNAPSHOT_CRDS_VERSION:-v8.7.1}
argo_cd_version=${POCK8S_RIG_ARGO_CD_VERSION:-v3.6.7}
cilium_version=${POCK8S_RIG_CILIUM_VERSION:-v1.20.6}
mkdir -p "$dir"
dir=$(cd "$dir" && pwd)
kubeconfig=$dir/kubeconfig
context=k3d-$name
export KUBECONFIG=$kubeconfig

for pack in $packs; do
  case $pack in
  flux | cert-manager | cloudnative-pg | argo-cd | cilium) ;;
  *)
    echo "unknown pack $pack: use flux, cert-manager, cloudnative-pg, argo-cd, cilium" >&2
    exit 2
    ;;
  esac
done
# The Barman Cloud plugin needs cert-manager, so cert-manager comes first, whatever order the packs were named in.
ordered=
for pack in flux cert-manager cloudnative-pg argo-cd cilium; do
  case " $packs " in *" $pack "*) ordered="$ordered $pack" ;; esac
done
packs=$ordered

# The git server: git's http-backend behind busybox's httpd, in the namespace pock8s-it-git, with two repositories on
# branch main: demo.git of one ConfigMap (Flux's), and argo.git with a folder per state of an Argo CD Application (each
# key of the ConfigMap that starts with `argo_` is a file `<folder>/<file>`). Made once, whichever packs ask for it.
git_made=
git_up() {
  [ -n "$git_made" ] && return 0
  git_made=1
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
    mkdir -p /srv/www/cgi-bin /srv/git /tmp/work /tmp/argo
    printf '#!/bin/sh\nexport GIT_PROJECT_ROOT=/srv/git GIT_HTTP_EXPORT_ALL=1\nexec /usr/libexec/git-core/git-http-backend\n' \
      >/srv/www/cgi-bin/git
    chmod +x /srv/www/cgi-bin/git
    cd /tmp/work
    git init -q -b main .
    printf 'apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: pock8s-it-git\ndata:\n  greeting: hello\n' >configmap.yaml
    git add . && git -c user.name=pock8s-it -c user.email=pock8s-it@invalid commit -qm demo
    git clone -q --bare /tmp/work /srv/git/demo.git
    cd /tmp/argo
    git init -q -b main .
    for file in /serve/argo_*; do
      name=${file#/serve/argo_}
      mkdir -p "${name%%_*}"
      cp "$file" "${name%%_*}/${name#*_}"
    done
    git add . && git -c user.name=pock8s-it -c user.email=pock8s-it@invalid commit -qm argo
    git clone -q --bare /tmp/argo /srv/git/argo.git
    touch /tmp/ready
    exec busybox-extras httpd -f -p 8080 -h /srv/www
  # healthy: one ConfigMap. degraded: a Deployment whose image never pulls, past its progress deadline at once.
  # progressing: the same with a deadline of a day. suspended: a paused Deployment. suspended-refused: the same Deployment
  # with another selector, which the API server refuses on the live one (a selector is immutable), so a sync from
  # suspended to it fails and leaves it paused. invalid: a Service the API server refuses (a port out of range), so a
  # sync of it fails.
  argo_healthy_configmap.yaml: |
    apiVersion: v1
    kind: ConfigMap
    metadata: {name: pock8s-it-argo}
    data: {greeting: hello}
  argo_degraded_deployment.yaml: |
    apiVersion: apps/v1
    kind: Deployment
    metadata: {name: pock8s-it-degraded}
    spec:
      progressDeadlineSeconds: 10
      selector: {matchLabels: {app: pock8s-it-degraded}}
      template:
        metadata: {labels: {app: pock8s-it-degraded}}
        spec:
          containers:
            - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
  argo_progressing_deployment.yaml: |
    apiVersion: apps/v1
    kind: Deployment
    metadata: {name: pock8s-it-progressing}
    spec:
      progressDeadlineSeconds: 86400
      selector: {matchLabels: {app: pock8s-it-progressing}}
      template:
        metadata: {labels: {app: pock8s-it-progressing}}
        spec:
          containers:
            - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
  argo_suspended_deployment.yaml: |
    apiVersion: apps/v1
    kind: Deployment
    metadata: {name: pock8s-it-suspended}
    spec:
      paused: true
      selector: {matchLabels: {app: pock8s-it-suspended}}
      template:
        metadata: {labels: {app: pock8s-it-suspended}}
        spec:
          containers:
            - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
  argo_suspended-refused_deployment.yaml: |
    apiVersion: apps/v1
    kind: Deployment
    metadata: {name: pock8s-it-suspended}
    spec:
      paused: true
      selector: {matchLabels: {app: pock8s-it-suspended-refused}}
      template:
        metadata: {labels: {app: pock8s-it-suspended-refused}}
        spec:
          containers:
            - {name: none, image: "127.0.0.1:1/pock8s-it/none:0"}
  argo_invalid_service.yaml: |
    apiVersion: v1
    kind: Service
    metadata: {name: pock8s-it-invalid}
    spec:
      ports: [{port: 70000}]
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
}

flux_up() {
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

  git_up
}

cert_manager_up() {
  kubectl --kubeconfig "$kubeconfig" --context "$context" apply \
    -f "https://github.com/cert-manager/cert-manager/releases/download/$cert_manager_version/cert-manager.yaml" >/dev/null
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n cert-manager rollout status deployment --timeout=300s
  # The deployments run before the webhook serves: an issuer is admitted only once it does.
  for _ in $(seq 60); do
    if kubectl --kubeconfig "$kubeconfig" --context "$context" create --dry-run=server -o name -f - >/dev/null 2>&1 <<'EOF'; then
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata: {name: pock8s-it-probe}
spec: {selfSigned: {}}
EOF
      return 0
    fi
    sleep 5
  done
  echo "cert-manager's webhook did not admit an issuer in 5 minutes" >&2
  return 1
}

cnpg_up() {
  # Before the operator: it looks for the VolumeSnapshot CRDs once, when it starts.
  for crd in volumesnapshotclasses volumesnapshotcontents volumesnapshots; do
    kubectl --kubeconfig "$kubeconfig" --context "$context" apply -f \
      "https://raw.githubusercontent.com/kubernetes-csi/external-snapshotter/$snapshot_crds_version/client/config/crd/snapshot.storage.k8s.io_$crd.yaml" \
      >/dev/null
  done
  kubectl --kubeconfig "$kubeconfig" --context "$context" apply --server-side \
    -f "https://github.com/cloudnative-pg/cloudnative-pg/releases/download/v$cnpg_version/cnpg-$cnpg_version.yaml" >/dev/null
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n cnpg-system rollout status deployment --timeout=300s
  # The operator's webhook serves a little after its deployment is ready: a cluster is admitted only once it does.
  local admitted=
  for _ in $(seq 60); do
    if kubectl --kubeconfig "$kubeconfig" --context "$context" create --dry-run=server -o name -f - >/dev/null 2>&1 <<'EOF'; then
apiVersion: postgresql.cnpg.io/v1
kind: Cluster
metadata: {name: pock8s-it-probe, namespace: default}
spec: {instances: 1, storage: {size: 1Gi}}
EOF
      admitted=1
      break
    fi
    sleep 5
  done
  if [ -z "$admitted" ]; then
    echo "CloudNativePG's webhook did not admit a cluster in 5 minutes" >&2
    return 1
  fi

  # The S3 store: Versity's gateway on an emptyDir, its metadata in a side folder (no extended attributes needed).
  kubectl --kubeconfig "$kubeconfig" --context "$context" apply -f - <<'EOF'
apiVersion: v1
kind: Namespace
metadata: {name: pock8s-it-store}
---
apiVersion: apps/v1
kind: Deployment
metadata: {name: store, namespace: pock8s-it-store}
spec:
  selector: {matchLabels: {app: store}}
  template:
    metadata: {labels: {app: store}}
    spec:
      containers:
        - name: store
          image: docker.io/versity/versitygw:v1.12.0
          command: [sh, -c, 'mkdir -p /data/backups /meta && exec versitygw --port :7070 posix --sidecar /meta /data']
          env:
            - {name: ROOT_ACCESS_KEY, value: pock8s-it}
            - {name: ROOT_SECRET_KEY, value: pock8s-it-store-key}
          ports: [{containerPort: 7070}]
          readinessProbe: {tcpSocket: {port: 7070}, periodSeconds: 2}
          volumeMounts: [{name: data, mountPath: /data}, {name: meta, mountPath: /meta}]
      volumes: [{name: data, emptyDir: {}}, {name: meta, emptyDir: {}}]
---
apiVersion: v1
kind: Service
metadata: {name: store, namespace: pock8s-it-store}
spec:
  selector: {app: store}
  ports: [{port: 80, targetPort: 7070}]
EOF
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n pock8s-it-store rollout status deployment/store --timeout=300s

  case " $packs " in
  *" cert-manager "*)
    kubectl --kubeconfig "$kubeconfig" --context "$context" apply -f \
      "https://github.com/cloudnative-pg/plugin-barman-cloud/releases/download/$barman_cloud_version/manifest.yaml" >/dev/null
    kubectl --kubeconfig "$kubeconfig" --context "$context" -n cnpg-system rollout status deployment/barman-cloud --timeout=300s
    ;;
  esac
}

argo_cd_up() {
  # The core install: the CRDs, the application and ApplicationSet controllers, the repo server and redis; no API server,
  # no UI, no Dex. Server-side, as the ApplicationSet CRD is too large for a client-side apply.
  kubectl --kubeconfig "$kubeconfig" --context "$context" create namespace argocd
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd apply --server-side --force-conflicts \
    -f "https://raw.githubusercontent.com/argoproj/argo-cd/$argo_cd_version/manifests/core-install.yaml" >/dev/null
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd rollout status deployment --timeout=300s
  kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd rollout status statefulset --timeout=300s
  if [ "${POCK8S_RIG_ARGO_CD_PROGRESSIVE:-0}" = 1 ]; then
    kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd patch configmap argocd-cmd-params-cm --type merge \
      -p '{"data":{"applicationsetcontroller.enable.progressive.syncs":"true"}}'
    kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd rollout restart deployment/argocd-applicationset-controller
    kubectl --kubeconfig "$kubeconfig" --context "$context" -n argocd rollout status deployment/argocd-applicationset-controller \
      --timeout=300s
  fi
  git_up
}

cilium_up() {
  local crds=https://raw.githubusercontent.com/cilium/cilium/$cilium_version/pkg/k8s/apis/cilium.io/client/crds/v2
  for crd in ciliumnetworkpolicies ciliumclusterwidenetworkpolicies ciliumendpoints ciliumnodes ciliumidentities \
    ciliumloadbalancerippools; do
    kubectl --kubeconfig "$kubeconfig" --context "$context" apply --server-side -f "$crds/$crd.yaml" >/dev/null
    kubectl --kubeconfig "$kubeconfig" --context "$context" wait --for condition=Established --timeout=60s \
      "crd/$crd.cilium.io" >/dev/null
  done
}

case $cmd in
up)
  k3d cluster create "$name" --servers 1 --agents 0 --no-lb --servers-memory 3g \
    --registry-create "$name-registry:127.0.0.1:$port" \
    --k3s-arg '--disable=traefik@server:0' --k3s-arg '--disable=metrics-server@server:0' \
    --kubeconfig-update-default=false --kubeconfig-switch-context=false --wait
  # k3d writes 0.0.0.0, every address of this computer; the live tests take a loopback address only, which the
  # certificate names as well.
  k3d kubeconfig get "$name" | sed 's#https://0\.0\.0\.0:#https://127.0.0.1:#' >"$kubeconfig"
  env="POCK8S_IT_KUBECONFIG=$kubeconfig"
  for pack in $packs; do
    case $pack in
    flux)
      flux_up
      env="$env POCK8S_IT_FLUX_CONTEXT=$context POCK8S_IT_FLUX_REGISTRY=$name-registry:5000"
      env="$env POCK8S_IT_FLUX_GIT=http://git.pock8s-it-git.svc.cluster.local/cgi-bin/git/demo.git"
      ;;
    cert-manager)
      cert_manager_up
      env="$env POCK8S_IT_CERT_MANAGER_CONTEXT=$context"
      ;;
    cloudnative-pg)
      cnpg_up
      env="$env POCK8S_IT_CNPG_CONTEXT=$context POCK8S_IT_CNPG_STORE=http://store.pock8s-it-store.svc.cluster.local"
      case " $packs " in *" cert-manager "*) env="$env POCK8S_IT_CNPG_BARMAN_CLOUD=1" ;; esac
      ;;
    argo-cd)
      argo_cd_up
      env="$env POCK8S_IT_ARGO_CD_CONTEXT=$context"
      env="$env POCK8S_IT_ARGO_CD_GIT=http://git.pock8s-it-git.svc.cluster.local/cgi-bin/git/argo.git"
      if [ "${POCK8S_RIG_ARGO_CD_PROGRESSIVE:-0}" = 1 ]; then env="$env POCK8S_IT_ARGO_CD_PROGRESSIVE=1"; fi
      ;;
    cilium)
      cilium_up
      env="$env POCK8S_IT_CILIUM_CONTEXT=$context"
      ;;
    esac
  done

  echo
  echo "$env"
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
