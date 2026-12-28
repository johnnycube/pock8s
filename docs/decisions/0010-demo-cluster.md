# 0010: The demo is one made-up cluster in every build, chosen by a fixed id

Status: accepted (27 December 2026)

## Context

pock8s could only be tried with a real cluster and a credential for it. A person who looks at the app for the first time may have neither,
and a store's reviewer has neither. Debug builds had three demo clusters, built on the fakes of the tests and chosen by the name of their
host. No release held them.

## Decision

- There is one demo cluster, a row like any other with the fixed id `demo-cluster`, in every build. Nothing adds it but the user's tap, and
  it is behind the app lock.
- It has a module of its own, `data-demo`, which may use `domain` and coroutines and nothing else: no client library, no vault, no database.
- Its session factory stands in front of the gateway's, and the id alone decides. An import gives every cluster a random id, so none gets
  the demo's, and the demo's row never reaches the gateway, whatever it holds.
- Everything is answered from one state in memory, which lives as long as the app's process.
- A write goes the whole way of a real one: the window, the confirmation, the gate. The demo's ports check a ticket as the write channel
  does, and no step before them knows the demo.
- What the demo cannot carry out, its account may not do. So the app disables it with the missing permission, as on any cluster, and nothing
  is offered and then refused. Apply is the one thing with a sentence of its own.
- A port-forward listens on `127.0.0.1` and answers itself, with a fixed page. That listener is the only socket in the module; nothing in it
  opens a connection or looks up a name.
- What is done on the demo is not written to the action log: it changes nothing outside the app, and its lines would push out those of real
  clusters. The security log keeps its lines for the demo too: values that were shown, a setting that was lowered, the removal.
- The demo keeps its name and code, has no server to check or pin, and is never opened by a request of another app.
- The demo clusters of the debug builds are gone. No build has a fake in it.

## Consequences

- Every release carries the demo's code and data.
- The demo shows a part of the app: no Apply, Edit YAML, Prometheus, Secrets to open, or CRDs of its own.
- It is written by hand and does not follow kube-kmp, so the check of the minified build still needs a throwaway cluster.
- What was changed on it outlives its removal, until the process ends. The app says so when the demo is removed.
- The sheets that ask before a shell or a port-forward are the same as on any cluster. They say that it is logged, and that a forward uses
  your credentials, which is not so on the demo. The guide says that.
- Tests hold the rules: the check of the module's dependencies, a scan of the module's source, a whole visit to the demo that
  touches no network (its port-forward has a listener in memory there), one on the real database that looks at what a removal leaves, and
  one on the app's graph.
