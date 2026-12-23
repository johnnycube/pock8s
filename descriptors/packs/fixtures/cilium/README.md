# Cilium fixtures: built from the schemas, not recorded

The fixtures of the other packs are real objects, recorded with `kubectl get -o json` from a running operator. **These are
not.** The owner chose to check the Cilium pack by fixtures only (M6-3, step A6c): no Cilium agent or operator ran for them.
Each file was written by hand on 23 December 2026 from:

- the CRDs of Cilium **v1.20.6** (released 17 December 2026, the latest stable release then), from
  `pkg/k8s/apis/cilium.io/client/crds/v2/` of Cilium's repository at the tag `v1.20.6`: `ciliumnetworkpolicies`,
  `ciliumclusterwidenetworkpolicies`, `ciliumendpoints`, `ciliumnodes`, `ciliumidentities` and
  `ciliumloadbalancerippools`, all served at `cilium.io/v2`;
- what Cilium's code at that tag writes into them, read in the source:
  - an endpoint's status (`pkg/endpoint/endpoint_status.go`): the agent folds restoring, regenerating, waiting to
    regenerate, disconnecting and disconnected into `ready`, writes a log entry with code `failed` while Envoy rejects
    the endpoint's policy, and no longer writes `status.policy`, `status.health` or `status.controllers`. An endpoint is
    named after its Pod, carries the Pod's labels and an owner reference to it (`pkg/endpointmanager/endpointsynchronizer.go`);
  - a policy's `Valid` condition (`operator/pkg/networkpolicy/validator.go`): `True` with "Policy validation succeeded",
    or `False` with the error, no reason. The two errors used are of that code: a `nodeSelector` in a namespaced policy,
    and an `endPort` below its port (`pkg/policy/api/rule_validation.go`);
  - an identity's metadata (`pkg/k8s/identitybackend/identity.go`): named by its number, only the namespace copied into
    `metadata.labels`, every label in `security-labels` keyed by its source (`k8s:`);
  - a node's operator error (`operator/pkg/ipam/allocator/podcidr/podcidr.go`): "allocator full" when cluster-pool IPAM
    has no pod CIDR left;
  - a load balancer IP pool's conditions (`operator/pkg/lbipam/lbipam.go`): the counts as messages of `cilium.io/IPsTotal`,
    `cilium.io/IPsAvailable` and `cilium.io/IPsUsed` (the first two written from big integers, so a dual-stack pool with
    an IPv6 /64 counts beyond 64 bits; the first and last address of each block count as used), and
    `cilium.io/PoolConflict` with the reasons `resolved` and `cidr_overlap`.

Names, addresses, numbers and times are made up; addresses come from the documentation ranges, the k3d network or Cilium's
default pod CIDRs. The messages are the ones of the code above, but where the code builds them from parts, the parts are
made up too. What a running Cilium writes beside them (fields of a cloud's IPAM, the order of list entries) may differ.

`LiveCiliumFixturesTest` has the API server check every file against those CRDs: on a k3d cluster with the CRDs and
nothing else of Cilium (`POCK8S_RIG_PACKS=cilium tools/pack-rig.sh up <dir>`), it creates each object with strict field
validation, writes its status through the `status` subresource where the CRD has one, and requires the object read back
to be the file exactly (no field pruned or defaulted). Only the metadata the server owns and the owner references are left
out of the comparison. It passed on 23 December 2026, k3s v1.35.5.

After changing a file, run that test, then `CiliumPackContractTest` with `POCK8S_RECORD_CONTRACT=1` and read the diff of
the goldens in `../../contract/cilium`.
