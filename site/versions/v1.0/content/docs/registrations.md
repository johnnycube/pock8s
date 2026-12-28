---
title: Read-only and admin registrations
description: Add the same cluster to pock8s twice, read-only for browsing and as admin for changes, and create a read-only kubeconfig for the first.
linkTitle: Read-only and admin
weight: 9
---

Each cluster you add to pock8s has exactly one identity: the one in the kubeconfig you imported. There are no
several identities per cluster. If you want more safety than the [write window](../write-safety/) gives you, add the
same cluster twice:

- a **read-only registration** for everyday browsing: a user or service account that is bound to read-only RBAC, for
  example the built-in `view` ClusterRole,
- an **admin registration** that you use only for changes: the credentials of an admin or of a user with the `edit`
  ClusterRole.

Give them names you can tell apart, for example `homelab-view` and `homelab-admin`, and different codes for the dock.

## What each one does

| | Read-only registration | Admin registration |
| --- | --- | --- |
| Everyday use | Yes: browse, YAML, events, logs | No |
| Writes | The cluster refuses every one | Allowed by the cluster, and still behind pock8s's [write window](../write-safety/) |
| Lost phone | Read access only | The credentials can change the cluster |

The server enforces the first row of that table, not the app. Whatever pock8s does, a request from the read-only
registration is sent with the read-only identity, and the API server answers a change with `403 Forbidden`. A bug in
the app, a wrong tap or a stolen unlocked phone cannot get past RBAC. In pock8s the actions that this identity may
not run stay visible and disabled, with the verb that is missing, and kinds it may not read are counted in a row you
can open; see [Browse resources](../browse/).

The admin registration gets nothing extra from pock8s. A write from it needs an open write window, the
confirmation of its action and the entry in the action log, as for any cluster. Opening the window of one
registration leaves the other one read-only, because a window belongs to one cluster in the list.

## Two registrations of the same server

A write gets the strictest friction of every registration that points to the same server, so the read-only
registration cannot become a weaker way to write. Say `homelab-view` is marked Lab, and `homelab-admin`, the same API
server, is marked Production: a change through `homelab-view` then needs the write window of `homelab-view` and the
confirmation of Production, as one through `homelab-admin` does. A shell or a port-forward counts as a write if either
registration says so. The window you open is the one of the registration you write through; opening it for one leaves
the other one closed.

The same server means the same address: `https`, the host and the port (443 when none is given) and any path after
it. Upper and lower case in the host and a slash at the end do not count, and neither do the CA or the credentials.
Another port or another path is another server, and keeps its own settings.

If you add or change a registration of the same server while a confirmation sheet is open, pock8s refuses that
confirmation, and you confirm again with the new friction.

## Create a read-only kubeconfig

You need `kubectl` and admin access on your computer. The names `pock8s-reader` and `kube-system` below are only
examples.

1. Create a service account and bind it to the `view` ClusterRole for the whole cluster. A RoleBinding in one
   namespace gives the same role in that namespace only:

   ```
   kubectl create serviceaccount pock8s-reader -n kube-system
   kubectl create clusterrolebinding pock8s-reader \
     --clusterrole=view --serviceaccount=kube-system:pock8s-reader
   # one namespace only:
   # kubectl create rolebinding pock8s-reader -n shop \
   #   --clusterrole=view --serviceaccount=kube-system:pock8s-reader
   ```

2. Get a token. This one expires, after the time you give with `--duration` (the server may shorten it):

   ```
   TOKEN=$(kubectl create token pock8s-reader -n kube-system --duration=24h)
   ```

   A token that does not expire is a Secret of type `kubernetes.io/service-account-token`; see [the Kubernetes
   documentation](https://kubernetes.io/docs/tasks/configure-pod-container/configure-service-account/#manually-create-an-api-token-for-a-serviceaccount).
   It is a longer-lived secret on your phone, so prefer the short one. pock8s cannot replace a token that is still
   stored: when it expired, remove the cluster and add it again with the new one.

3. Write a kubeconfig of its own. Embed the CA: pock8s does not read files on your computer.

   ```
   kubectl config view --minify --flatten \
     -o jsonpath='{.clusters[0].cluster.certificate-authority-data}' | base64 -d > ca.crt
   SERVER=$(kubectl config view --minify -o jsonpath='{.clusters[0].cluster.server}')
   OUT=--kubeconfig=reader.kubeconfig
   kubectl config set-cluster homelab --server="$SERVER" --certificate-authority=ca.crt --embed-certs=true $OUT
   kubectl config set-credentials pock8s-reader --token="$TOKEN" $OUT
   kubectl config set-context homelab-view --cluster=homelab --user=pock8s-reader $OUT
   kubectl config use-context homelab-view $OUT
   ```

   `--flatten` copies a CA that your kubeconfig names as a file (`certificate-authority:`) into the data field, so
   `ca.crt` is never empty. If it still is, your cluster has no CA of its own in the kubeconfig: stop and check
   with whoever runs the cluster.

4. Check it before it leaves your computer: `kubectl --kubeconfig=reader.kubeconfig auth can-i create pods` must
   say `no`, and `kubectl --kubeconfig=reader.kubeconfig get pods -A` must work.

5. Copy `reader.kubeconfig` to the phone, [add the cluster](../add-cluster/), and delete the file from the phone and
   from your computer when it is imported.

`view` is deliberately narrow. It does not include Secrets, and it does not cover every cluster-wide kind, so some
lists show as forbidden. Add a read-only rule for what you need rather than a broader role. The role is described in
[the Kubernetes documentation](https://kubernetes.io/docs/reference/access-authn-authz/rbac/#user-facing-roles).

A user that signs in with [OIDC](../sign-in/) works the same way: bind the user or one of its groups to `view`.

For the admin registration, import the kubeconfig of an admin, or of a user with the `edit` role, as usual, and set
its environment as you would for any cluster.
