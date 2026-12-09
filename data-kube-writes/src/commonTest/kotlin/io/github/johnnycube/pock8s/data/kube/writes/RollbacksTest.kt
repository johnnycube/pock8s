package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.KubeObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The request of `kubectl rollout undo`, as [Rollbacks] writes it; `StandardActionsWriteTest` in data-kube sends it. */
class RollbacksTest {
    private fun obj(json: String) = KubeObject.parse(json.trimIndent())

    private val deployment get() = obj(
        """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"api","namespace":"shop","uid":"uid-api",
        "annotations":{"deployment.kubernetes.io/revision":"3"}},
        "spec":{"replicas":3,"selector":{"matchLabels":{"app":"api"}},
        "template":{"metadata":{"labels":{"app":"api"}},"spec":{"containers":[{"name":"api","image":"api:3"}]}}}}""",
    )

    private fun replicaSet(name: String, revision: Int, image: String, ownerUid: String = "uid-api") = obj(
        """{"apiVersion":"apps/v1","kind":"ReplicaSet","metadata":{"name":"$name","namespace":"shop","uid":"uid-$name",
        "labels":{"app":"api","pod-template-hash":"h$revision"},
        "annotations":{"deployment.kubernetes.io/revision":"$revision","kubernetes.io/change-cause":"to $image"},
        "ownerReferences":[{"apiVersion":"apps/v1","kind":"Deployment","name":"api","uid":"$ownerUid","controller":true}]},
        "spec":{"replicas":0,"selector":{"matchLabels":{"app":"api","pod-template-hash":"h$revision"}},
        "template":{"metadata":{"labels":{"app":"api","pod-template-hash":"h$revision"}},
        "spec":{"containers":[{"name":"api","image":"$image"}]}}}}""",
    )

    /**
     * kubectl's `annotationsToSkip` (M4-2 review N3): the Deployment keeps its own bookkeeping and the newer scheduling
     * keys of kubectl master, an old ReplicaSet's values never replace them, and a key the Deployment lacks is not added.
     */
    @Test
    fun anUndoKeepsTheDeploymentsSchedulingAnnotations() {
        val scheduling = listOf(
            "scheduling.k8s.io/workload-name",
            "scheduling.k8s.io/group-template-name",
            "scheduling.k8s.io/parent-compositepodgroup",
        )
        assertTrue(Rollbacks.ROLLBACK_SKIPPED_ANNOTATIONS.containsAll(scheduling))
        fun annotated(json: String, values: Map<String, String>) = obj(
            json.replace(
                """"annotations":{""",
                """"annotations":{""" + values.entries.joinToString("") { (key, value) -> """"$key":"$value",""" },
            ),
        )
        val deploymentJson = deployment.raw.toString()
        val replicaSetJson = replicaSet("api-h2", 2, "api:2").raw.toString()
        val current = annotated(deploymentJson, scheduling.take(2).associateWith { "now-${it.substringAfter('/')}" })
        val old = annotated(replicaSetJson, scheduling.associateWith { "old-${it.substringAfter('/')}" })
        val body = checkNotNull(Rollbacks.undoBody("uid-api", current, 2, old))
        val annotations = Json.parseToJsonElement(body).jsonArray[2].jsonObject.getValue("value").jsonObject
        assertEquals("now-workload-name", annotations["scheduling.k8s.io/workload-name"]?.jsonPrimitive?.content)
        assertEquals("now-group-template-name", annotations["scheduling.k8s.io/group-template-name"]?.jsonPrimitive?.content)
        assertFalse("scheduling.k8s.io/parent-compositepodgroup" in annotations, "a key the Deployment lacks stays out")
        assertEquals("3", annotations["deployment.kubernetes.io/revision"]?.jsonPrimitive?.content)
        assertEquals("to api:2", annotations["kubernetes.io/change-cause"]?.jsonPrimitive?.content)
    }

    /** Nothing is written for a Deployment or a ReplicaSet that is not what the user confirmed. */
    @Test
    fun anUndoOfAnotherDeploymentOrRevisionHasNoBody() {
        assertNull(Rollbacks.undoBody("uid-other", deployment, 2, replicaSet("api-h2", 2, "api:2")))
        assertNull(Rollbacks.undoBody("uid-api", deployment, 2, replicaSet("api-h2", 2, "api:2", ownerUid = "uid-other")))
        assertNull(Rollbacks.undoBody("uid-api", deployment, 2, replicaSet("api-h2", 4, "api:2")))
        assertTrue(Rollbacks.undoBody("uid-api", deployment, 2, replicaSet("api-h2", 2, "api:2")) != null)
    }
}
