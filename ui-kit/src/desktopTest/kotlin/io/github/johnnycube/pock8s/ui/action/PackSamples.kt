package io.github.johnnycube.pock8s.ui.action

import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.guard.WriteTarget

/** A Flux suspend at T3 and a CloudNativePG backup create at T2, as the sheet shows them (0.5 step A4b). */
internal object PackSamples {
    val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
    val web = ObjectRef(kustomization, "shop", "web")
    const val SUSPEND_BODY = """{"spec":{"suspend":true},"metadata":{"uid":"6f1c2a9e-3b7d-4e0a-9c55-0d2e8b1f7a42"}}"""

    val suspendCall: CallPreview = CallPreview.of(
        ActionRequest(ActionVerb.PATCH, kustomization, "shop", listOf("web"), patchType = PatchType.MERGE, body = SUSPEND_BODY),
    )
    val lab = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Kustomization", listOf("web"))

    val typed = Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false)

    /** T3: every Flux action stays T3, so the name is typed. */
    fun suspendAccepted() = PackStep.Confirm(web, "Suspend", lab, suspendCall, PackDryRun.Accepted, typed)

    fun suspendRunning() = PackStep.Confirm(web, "Suspend", lab, suspendCall, PackDryRun.Running)

    val cnpgCluster = GroupKind("postgresql.cnpg.io", "Cluster")
    val db = ObjectRef(cnpgCluster, "shop", "db")
    const val BACKUP_BODY =
        """{"apiVersion":"postgresql.cnpg.io/v1","kind":"Backup","metadata":{"name":"db-20261222093000","namespace":"shop"},""" +
            """"spec":{"cluster":{"name":"db"}}}"""
    val backupCall: CallPreview = CallPreview.of(
        ActionRequest(
            ActionVerb.CREATE,
            GroupKind("postgresql.cnpg.io", "Backup"),
            "shop",
            listOf("db-20261222093000"),
            body = BACKUP_BODY,
        ),
    )
    val staging = WriteTarget("STG", "staging-eu", Environment.STAGING, "shop", "Backup", listOf("db-20261222093000"))

    /** T2: a create in the object's namespace, confirmed on its dry run's diff with a plain button off production. */
    fun backupAccepted() = PackStep.Confirm(
        db,
        "Backup now",
        staging,
        backupCall,
        PackDryRun.Accepted,
        Friction.DiffConfirm(holdToConfirm = false),
    )
}
