package io.github.johnnycube.pock8s.feature.detail.yaml

/** YAML as the adapter produces it: a Deployment, and a generator for very large objects. */
object YamlSamples {
    val deployment: String = """
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: api
          namespace: shop
          labels:
            app: api
          annotations:
            kubectl.kubernetes.io/last-applied-configuration: '***'
        spec:
          replicas: 3
          paused: false
          progressDeadlineSeconds: 600
          template:
            spec:
              containers:
              - name: api
                image: "registry.example.com/api:1.4.2" # pinned
                args:
                - --port=8080
                resources: ~
              initContainers: []
        status:
          readyReplicas: 3
          conditions:
          - type: Available
            status: "True"
    """.trimIndent()

    val configMapWithScript: String = """
        data:
          run.sh: |
            #!/bin/sh
            echo key: value
            exit 0
          other: plain
    """.trimIndent()

    /** A ConfigMap-like object of about [lines] lines with nested maps, sequences and block scalars. */
    fun large(lines: Int): String = buildString {
        appendLine("apiVersion: v1")
        appendLine("kind: ConfigMap")
        appendLine("metadata:")
        appendLine("  name: huge")
        appendLine("data:")
        var count = 5
        var item = 0
        while (count < lines) {
            appendLine("  entry-$item:")
            appendLine("    enabled: ${item % 2 == 0}")
            appendLine("    weight: ${item * 3}")
            appendLine("    hosts:")
            appendLine("    - name: host-$item.example.com # primary")
            appendLine("      port: 8443")
            appendLine("    script: |")
            appendLine("      echo $item: started")
            appendLine("      exit 0")
            count += 9
            item++
        }
    }
}
