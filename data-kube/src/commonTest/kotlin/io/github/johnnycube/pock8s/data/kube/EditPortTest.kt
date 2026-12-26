package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.EditFixtures.APPLIED_MARK
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAPS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAP_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.DEPLOYMENTS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.DEPLOYMENT_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD_PLAIN
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRET_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.USER
import io.github.johnnycube.pock8s.data.kube.EditFixtures.canonical
import io.github.johnnycube.pock8s.data.kube.EditFixtures.lineOf
import io.github.johnnycube.pock8s.data.kube.EditFixtures.removeLine
import io.github.johnnycube.pock8s.data.kube.EditFixtures.replaceLine
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class EditPortTest {
    private fun Rig.seedSecret(obj: KubeObject = EditFixtures.secret()) = client.put(SECRETS_RESOURCE, obj)

    private fun EditPreparation.Invalid.kinds(): List<EditProblem.Kind> = problems.map { it.kind }

    // Opening

    @Test
    fun aSecretOpensWithATokenForEveryMaskedValueAndNoValue() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        assertEquals(SECRET_REF, base.ref)
        assertEquals("v1", base.apiVersion)
        assertEquals("uid-db", base.uid)
        assertEquals("41", base.resourceVersion)
        assertFalse(base.truncated)
        val tokens = Regex("⟪masked:[0-9a-f]{32}:[0-9]⟫").findAll(base.text).map { it.value }.toList()
        assertEquals(4, tokens.size, base.text)
        assertEquals(1, tokens.map { it.substringAfter(':').substringBefore(':') }.distinct().size, "one nonce per opening")
        assertTrue("team: payments" in base.text, base.text)
        assertTrue("owner: \"⟪masked:" in base.text || "owner: ⟪masked:" in base.text, base.text)
        assertFalse("managedFields" in base.text, base.text)
        val masked = assertIs<FieldNode.Masked>(base.content.at("data", "password"))
        assertEquals("supersecret".length, masked.length)
        assertNotNull(masked.fingerprint)
        assertIs<FieldNode.Masked>(base.content.at("metadata", "annotations", SecretMasking.LAST_APPLIED))
        assertNotEquals(masked.fingerprint, (base.content.at("data", "user") as FieldNode.Masked).fingerprint)
    }

    @Test
    fun everyOpeningHasItsOwnNonce() = runTest {
        val rig = Rig().apply { seedSecret() }
        val first = rig.open(SECRET_REF)
        val second = rig.open(SECRET_REF)
        assertNotEquals(lineOf(first.text, "password:"), lineOf(second.text, "password:"))
        assertEquals(first.content, second.content, "the fingerprints are the process's, not the opening's")
    }

    @Test
    fun aTruncatedObjectOpensAsTruncatedWithoutItsTextAndCannotBePrepared() = runTest {
        val rig = Rig()
        val cut = EditFixtures.configMap()
        rig.client.put(CONFIG_MAPS_RESOURCE, cut)
        rig.client.failNext(Verb.GET, KubeException.Decode("too many values", overLimit = true))
        val base = rig.open(CONFIG_MAP_REF)
        assertTrue(base.truncated)
        assertEquals("", base.text)
        assertEquals(FieldNode.Fields.Empty, base.content)
        val prepared = assertIs<EditPreparation.Failed>(rig.prepare(base, canonicalYaml(cut)))
        assertIs<KubeFailure.Unexpected>(prepared.failure)
    }

    @Test
    fun aKindWithoutUpdateIsNotOpenedAndNothingIsRead() = runTest {
        val rig = Rig()
        val failure = rig.openOutcome(ObjectRef(GroupKind("events.k8s.io", "Event"), "team-a", "e1")).failureOrNull()
        assertIs<KubeFailure.Unexpected>(failure)
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun aMissingObjectIsNotFound() = runTest {
        assertIs<KubeFailure.NotFound>(Rig().openOutcome(SECRET_REF).failureOrNull())
    }

    // Round trips

    @Test
    fun anUneditedSecretRendersToItsOwnBodyByteForByteAndGivesAnEmptyDiff() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val edit = rig.ready(base, base.text)
        assertEquals(canonical(EditFixtures.secret()), edit.body)
        assertEquals(base.content, edit.content)
        assertTrue(ObjectDiff.changes(base.content, edit.content, base.listKeys, Noise(base.statusSubresource)).isEmpty())
        assertTrue(ObjectDiff.of(base.content, edit.content, edit.content, base.ref.kind, base.listKeys).isEmpty)
        assertEquals(edit.body, KubeObject.parse(edit.body).raw.toString(), "the body is its own canonical form")
    }

    @Test
    fun theMaskedValuesAndTheLastAppliedCopyStayByteForByteWhenALabelIsEdited() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val edit = rig.ready(base, base.text.replace("team: payments", "team: billing"))
        val sent = Json.parseToJsonElement(edit.body).jsonObject
        val live = EditFixtures.secret().raw
        assertEquals(live["data"], sent["data"])
        assertEquals(
            live.getValue("metadata").jsonObject.getValue("annotations").jsonObject[SecretMasking.LAST_APPLIED],
            sent.getValue("metadata").jsonObject.getValue("annotations").jsonObject[SecretMasking.LAST_APPLIED],
        )
        assertEquals(canonical(EditFixtures.secret()).replace("\"team\":\"payments\"", "\"team\":\"billing\""), edit.body)
        val changes = ObjectDiff.changes(base.content, edit.content, base.listKeys, Noise(false))
        assertEquals(listOf(ObjectPath.of("metadata", "labels", "team")), changes.map { it.path })
    }

    /** kapp keeps the whole object in an annotation of its own: hidden like a value, sent back as it was, removable. */
    @Test
    fun anotherToolsCopyInAnAnnotationIsHiddenAndSentBackUnchanged() = runTest {
        val copy = """{\"data\":{\"password\":\"$PASSWORD\"}}\n"""
        val live = canonical(EditFixtures.secret()).replace("\"owner\":\"ops\"", "\"kapp.k14s.io/original\":\"$copy\",\"owner\":\"ops\"")
        val rig = Rig().apply { seedSecret(EditFixtures.obj(live)) }
        val base = rig.open(SECRET_REF)
        assertFalse(PASSWORD in base.text, base.text)
        val masked = assertIs<FieldNode.Masked>(base.content.at("metadata", "annotations", "kapp.k14s.io/original"))
        assertNotNull(masked.fingerprint)
        assertEquals(live, rig.ready(base, base.text).body)
        val edit = rig.ready(base, base.text.replace("team: payments", "team: billing"))
        assertEquals(live.replace("\"team\":\"payments\"", "\"team\":\"billing\""), edit.body)
        val removed = rig.ready(base, removeLine(base.text, "kapp.k14s.io/original:"))
        assertFalse("kapp" in removed.body, "a removed line removes the annotation")
        assertTrue("\"owner\":\"ops\"" in removed.body, "and keeps the other one")
    }

    @Test
    fun aSecretsAnnotationTypedIntoTheTextIsRefusedLikeAValue() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val invalid = rig.invalid(base, replaceLine(base.text, "owner:", "    owner: dev"))
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), invalid.kinds())
        assertEquals("metadata.annotations.owner", invalid.problems.single().path)
        val added = rig.invalid(base, replaceLine(base.text, "owner:", "${lineOf(base.text, "owner:")}\n    note: x"))
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), added.kinds())
    }

    @Test
    fun theLastAppliedAnnotationOfAnyKindRoundTripsByteForByte() = runTest {
        val rig = Rig().apply { client.put(CONFIG_MAPS_RESOURCE, EditFixtures.configMap()) }
        val base = rig.open(CONFIG_MAP_REF)
        assertIs<FieldNode.Masked>(base.content.at("metadata", "annotations", SecretMasking.LAST_APPLIED))
        assertFalse("\\\"mode\\\"" in base.text, base.text)
        assertEquals(canonical(EditFixtures.configMap()), rig.ready(base, base.text).body)
        val edited = rig.ready(base, base.text.replace("umask: \"0777\"", "umask: \"0755\""))
        assertEquals(canonical(EditFixtures.configMap()).replace("0777", "0755"), edited.body)
    }

    @Test
    fun aRemovedTokenRemovesItsValueAndKeepsTheOthers() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val edit = rig.ready(base, removeLine(base.text, "password:"))
        val data = Json.parseToJsonElement(edit.body).jsonObject.getValue("data").jsonObject
        assertEquals(setOf("user"), data.keys)
        assertEquals(USER, data.getValue("user").jsonPrimitive.content)
        assertEquals(null, edit.content.at("data", "password"))
    }

    @Test
    fun anEditWithoutAKeptTokenReadsNothing() = runTest {
        val rig = Rig().apply { client.put(CONFIG_MAPS_RESOURCE, EditFixtures.configMap(lastApplied = false)) }
        val base = rig.open(CONFIG_MAP_REF)
        val reads = rig.client.calls.count { it.verb == Verb.GET }
        rig.ready(base, base.text.replace("mode: \"on\"", "mode: \"off\""))
        assertEquals(reads, rig.client.calls.count { it.verb == Verb.GET })
    }

    // Tokens

    @Test
    fun aMovedTokenIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val passwordToken = lineOf(base.text, "password:").substringAfter("password: ")
        val userToken = lineOf(base.text, "user:").substringAfter("user: ")
        val swapped = replaceLine(replaceLine(base.text, "password:", "  password: $userToken"), "user:", "  user: $passwordToken")
        val invalid = rig.invalid(base, swapped)
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED, EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds())
        assertEquals(setOf("data.password", "data.user"), invalid.problems.map { it.path }.toSet())
        assertTrue(invalid.problems.all { it.line != null && it.column != null })
    }

    @Test
    fun aCopiedTokenIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val token = lineOf(base.text, "password:").substringAfter("password: ")
        val copied = base.text.replace("team: payments", "team: payments\n    copy: $token")
        val invalid = rig.invalid(base, copied)
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds())
        assertEquals("metadata.labels.copy", invalid.problems.single().path)
        // Into the Secret's data, where only a value's own token may stand, it is the same.
        val intoData = replaceLine(base.text, "user:", "${lineOf(base.text, "user:")}\n  copy: $token")
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), rig.invalid(base, intoData).kinds())
    }

    @Test
    fun anEditedTokenIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val token = lineOf(base.text, "password:").substringAfter("password: ")
        val nonce = token.substringAfter("masked:").substringBefore(':')
        val variants = listOf(
            token.substringAfterLast(':').dropLast(1).toInt().let { number -> token.replace(":$number⟫", ":${(number + 1) % 3}⟫") },
            token.replace(nonce, nonce.reversed()),
            token.dropLast(1),
            "$token!",
            "x$token",
        )
        for (variant in variants) {
            val invalid = rig.invalid(base, replaceLine(base.text, "password:", "  password: \"$variant\""))
            assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds(), variant)
            assertEquals("data.password", invalid.problems.single().path)
        }
    }

    @Test
    fun aTokenOfAnotherOpeningIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val first = rig.open(SECRET_REF)
        val second = rig.open(SECRET_REF)
        val invalid = rig.invalid(second, replaceLine(second.text, "password:", lineOf(first.text, "password:")))
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds())
    }

    @Test
    fun aTokenAsAKeyIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val token = lineOf(base.text, "password:").substringAfter("password: ")
        val invalid = rig.invalid(base, base.text.replace("team: payments", "team: payments\n    \"$token\": x"))
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds())
    }

    @Test
    fun clusterTextThatLooksLikeATokenIsNeverTakenForOne() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val forged = "⟪masked:" + "0".repeat(32) + ":0⟫"
        val invalid = rig.invalid(base, replaceLine(base.text, "password:", "  password: \"$forged\""))
        assertEquals(listOf(EditProblem.Kind.TOKEN_MISPLACED), invalid.kinds())
    }

    @Test
    fun aNewValueWhereAMaskedOneWasIsRefused() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val typed = rig.invalid(base, replaceLine(base.text, "password:", "  password: bmV3"))
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), typed.kinds())
        assertEquals("data.password", typed.problems.single().path)
        val added = rig.invalid(base, replaceLine(base.text, "user:", "${lineOf(base.text, "user:")}\n  token: bmV3"))
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), added.kinds())
        val stringData = rig.invalid(base, base.text.trimEnd() + "\nstringData:\n  password: plain\n")
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), stringData.kinds())
        assertEquals("stringData.password", stringData.problems.single().path)
        assertTrue(typed.problems.single().toString().let { "bmV3" !in it })
    }

    @Test
    fun aNewLastAppliedAnnotationIsAMaskedValueSet() = runTest {
        val rig = Rig().apply { client.put(CONFIG_MAPS_RESOURCE, EditFixtures.configMap(lastApplied = false)) }
        val base = rig.open(CONFIG_MAP_REF)
        val annotation = "metadata:\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: \"{}\"\n"
        val text = base.text.replace("metadata:\n", annotation)
        val invalid = rig.invalid(base, text)
        assertEquals(listOf(EditProblem.Kind.MASKED_VALUE_SET), invalid.kinds())
        assertEquals("metadata.annotations.${SecretMasking.LAST_APPLIED}", invalid.problems.single().path)
    }

    @Test
    fun removingEveryValueOfASecretIsAnEdit() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val withoutData = base.text.lines().filterNot { "password:" in it || "user:" in it }
            .joinToString("\n") { if (it == "data:") "data: null" else it }
        val edit = rig.ready(base, withoutData)
        assertEquals("null", Json.parseToJsonElement(edit.body).jsonObject.getValue("data").toString())
    }

    // Identity and syntax

    @Test
    fun changingWhatNamesTheObjectOrItsVersionIsNoEdit() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val cases = mapOf(
            "name: db" to "name: db2",
            "namespace: team-a" to "namespace: team-b",
            "kind: Secret" to "kind: ConfigMap",
            "apiVersion: v1" to "apiVersion: v2",
            "uid: uid-db" to "uid: uid-other",
            "resourceVersion: \"41\"" to "resourceVersion: \"40\"",
        )
        for ((from, to) in cases) {
            assertTrue(from in base.text, from)
            val invalid = rig.invalid(base, base.text.replace(from, to))
            assertEquals(listOf(EditProblem.Kind.IDENTITY_CHANGED), invalid.kinds(), from)
            assertNotNull(invalid.problems.single().line, from)
        }
        val removed = rig.invalid(base, removeLine(base.text, "resourceVersion:"))
        assertEquals("metadata.resourceVersion", removed.problems.single().path)
        val managed = rig.invalid(base, base.text.replace("metadata:\n", "metadata:\n  managedFields: []\n"))
        assertEquals(listOf(EditProblem.Kind.MANAGED_FIELDS), managed.kinds())
    }

    @Test
    fun yamlErrorsGiveALineAndAColumnAndNeverTheText() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val broken = base.text.replace("team: payments", "team: \"hunter2-$PASSWORD_PLAIN")
        val syntax = rig.invalid(base, broken).problems.single()
        assertEquals(EditProblem.Kind.SYNTAX, syntax.kind)
        assertNotNull(syntax.line)
        assertNotNull(syntax.column)
        assertFalse("hunter2" in syntax.toString() || PASSWORD_PLAIN in syntax.toString(), syntax.toString())

        val duplicate = rig.invalid(base, base.text.replace("team: payments", "team: payments\n    team: hunter2")).problems.single()
        assertEquals(EditProblem.Kind.DUPLICATE_KEY, duplicate.kind)
        val line = base.text.lines().indexOfFirst { "team: payments" in it } + 2
        assertEquals(line, duplicate.line)
        assertFalse("hunter2" in duplicate.toString())

        val two = rig.invalid(base, base.text + "---\nkind: Secret\n").problems.single()
        assertEquals(EditProblem(EditProblem.Kind.SYNTAX, base.text.lines().size + 1, 1), two)
        assertEquals(EditProblem.Kind.SYNTAX, rig.invalid(base, "- a\n- b\n").problems.single().kind)
        assertEquals(EditProblem.Kind.SYNTAX, rig.invalid(base, "").problems.single().kind)
    }

    // Restore

    @Test
    fun valuesArePutBackOnlyFromTheObjectAtTheBaseVersion() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        // A newer object is a stale conflict, never a source of values, even when the value it holds is the same.
        rig.seedSecret(EditFixtures.secret(resourceVersion = "42"))
        val stale = assertIs<EditPreparation.Failed>(rig.prepare(base, base.text))
        assertEquals(KubeFailure.Conflict(ConflictReason.Stale), stale.failure)
        // A value that differs from the one the base showed is never put back, whatever the version says.
        rig.seedSecret(EditFixtures.secret(password = "b3RoZXI="))
        val failed = assertIs<EditPreparation.Failed>(rig.prepare(base, base.text))
        assertEquals(KubeFailure.Conflict(ConflictReason.Stale), failed.failure)
        // Another object under the same name has nothing to give.
        rig.seedSecret(EditFixtures.secret(uid = "uid-new"))
        assertEquals(KubeFailure.Changed(SECRET_REF), assertIs<EditPreparation.Failed>(rig.prepare(base, base.text)).failure)
        // Back at the base's version the values come from a read made now, not from the opening.
        rig.seedSecret()
        val reads = rig.client.calls.count { it.verb == Verb.GET }
        assertEquals(canonical(EditFixtures.secret()), rig.ready(base, base.text).body)
        assertEquals(reads + 1, rig.client.calls.count { it.verb == Verb.GET })
    }

    @Test
    fun aDraftOutlivesThePortItWasOpenedWith() = runTest {
        val opened = Rig().apply { seedSecret() }
        val base = opened.open(SECRET_REF)
        // The lock closes the session; the draft lives on in memory and is prepared by a new session's port.
        val later = Rig().apply { seedSecret() }
        assertEquals(canonical(EditFixtures.secret()), later.ready(base, base.text).body)
    }

    // Secret values never reach the domain

    @Test
    fun secretValuesNeverReachTheDomain() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        val edit = rig.ready(base, base.text.replace("team: payments", "team: billing"))
        val invalid = rig.invalid(base, replaceLine(base.text, "password:", "  password: \"$PASSWORD_PLAIN\""))
        val seen = listOf(
            base.text, base.content.toString(), base.ownership.toString(), base.listKeys.toString(), base.toString(),
            edit.content.toString(), edit.hints.toString(), edit.toString(), invalid.toString(),
        )
        for (text in seen) {
            for (value in listOf(PASSWORD, PASSWORD.dropLast(1), PASSWORD_PLAIN, USER, APPLIED_MARK)) assertFalse(value in text, text)
        }
        assertTrue(PASSWORD in edit.body, "the body, and only the body, carries the values to the server")
        // The domain's edit is made from the same body and tree, and shows neither the values nor the body.
        val ready = assertIs<EditPreparation.Ready>(rig.prepare(base, base.text.replace("team: payments", "team: billing")))
        assertEquals(edit.content, ready.edit.content)
        assertEquals(edit.hints, ready.edit.hints)
        for (value in listOf(PASSWORD, PASSWORD_PLAIN, USER, APPLIED_MARK)) assertFalse(value in ready.toString(), ready.toString())
        val rendered = assertIs<Outcome.Success<String>>(rig.port.render(base, edit.content)).value
        assertFalse(PASSWORD in rendered || APPLIED_MARK in rendered)
    }

    // Render

    @Test
    fun renderWritesTheBasesTokensAndNoMaskedValueItDoesNotHold() = runTest {
        val rig = Rig().apply { seedSecret() }
        val base = rig.open(SECRET_REF)
        assertEquals(Outcome.Success(base.text), rig.port.render(base, base.content))
        val merged = edited(base.content, "metadata", "labels", "team") { FieldNode.Text("billing") }
        val text = assertIs<Outcome.Success<String>>(rig.port.render(base, merged)).value
        assertEquals(canonical(EditFixtures.secret()).replace("payments", "billing"), rig.ready(base, text).body)
        // Another value at a masked place, or a masked value where the base has none, has no token.
        val otherValue = edited(base.content, "data", "password") { FieldNode.Masked(3, "0".repeat(64)) }
        assertIs<KubeFailure.Unexpected>(rig.port.render(base, otherValue).failureOrNull())
        val moved = edited(base.content, "data", "copy") { base.content.at("data", "password")!! }
        assertIs<KubeFailure.Unexpected>(rig.port.render(base, moved).failureOrNull())
    }

    // Ownership and list keys

    @Test
    fun ownersAndListKeysComeFromManagedFieldsOnThePathsTheDiffUses() = runTest {
        val rig = Rig().apply { client.put(DEPLOYMENTS_RESOURCE, EditFixtures.deployment()) }
        val base = rig.open(DEPLOYMENT_REF)
        assertTrue(base.statusSubresource)
        assertEquals(listOf("name"), base.listKeys.at(FieldPath(listOf(key("spec"), key("template"), key("spec"), key("containers")))))
        assertEquals(
            listOf("containerPort", "protocol"),
            base.listKeys.at(FieldPath(listOf(key("spec"), key("template"), key("spec"), key("containers"), item, key("ports")))),
        )
        val image = ObjectPath.of("spec", "template", "spec", "containers") +
            ObjectPath.Step.Item(listOf(Field("name", FieldNode.Text("web")))) + ObjectPath.Step.Key("image")
        val applier = FieldOwner("kubectl-client-side-apply", "Update", Instant.parse("2026-12-01T08:00:00Z"))
        assertEquals(listOf(applier), base.ownership.ownersOf(image))
        val replicas = ObjectPath.of("status", "replicas")
        assertEquals(
            listOf(FieldOwner("kube-controller-manager", "Update", Instant.parse("2026-12-03T10:00:00Z"), "status")),
            base.ownership.ownersOf(replicas),
        )
        // The edit's diff finds the owner of a changed image through the keyed item.
        val edit = rig.ready(base, base.text.replace("web:1.4.2", "web:1.5.0"))
        val diff =
            ObjectDiff.of(base.content, edit.content, edit.content, base.ref.kind, base.listKeys, base.ownership, base.statusSubresource)
        assertEquals(listOf(image), diff.entries.map { it.path })
        assertEquals(listOf(applier), diff.entries.single().owners)
        assertEquals(canonical(EditFixtures.deployment()).replace("web:1.4.2", "web:1.5.0"), edit.body)
    }

    // Schema advice

    @Test
    fun theSchemasAdviceIsPlacedOnTheTextAndNeverBlocks() = runTest {
        val unknown = ObjectPath.of("spec", "replicass")
        val rig = Rig(
            schema = SchemaReader { _, obj ->
                SchemaReading(
                    if ((obj["spec"] as JsonObject).containsKey("replicass")) {
                        listOf(SchemaHint(unknown, SchemaHint.Kind.UNKNOWN_FIELD))
                    } else {
                        emptyList()
                    },
                    emptyMap(),
                    truncated = false,
                )
            },
        )
        rig.client.put(DEPLOYMENTS_RESOURCE, EditFixtures.deployment())
        val base = rig.open(DEPLOYMENT_REF)
        val text = base.text.replace("replicas: 2\n  selector", "replicass: 2\n  selector")
        val hint = rig.ready(base, text).hints.single()
        assertEquals(EditProblem.Kind.UNKNOWN_FIELD, hint.kind)
        assertEquals("spec.replicass", hint.path)
        assertEquals(text.lines().indexOfFirst { "replicass" in it } + 1, hint.line)
    }

    private fun key(name: String) = io.github.johnnycube.pock8s.domain.model.FieldStep.Key(name)

    private val item = io.github.johnnycube.pock8s.domain.model.FieldStep.Item

    private fun canonicalYaml(obj: KubeObject): String = io.github.johnnycube.kubekmp.yaml.KubeYaml.encode(obj.raw)

    /** [content] with the value at [path] (keys only) set to what [value] gives. */
    private fun edited(content: FieldNode.Fields, vararg path: String, value: () -> FieldNode): FieldNode.Fields {
        fun set(node: FieldNode.Fields, at: Int): FieldNode.Fields {
            val name = path[at]
            val replacement = if (at == path.lastIndex) value() else set(node[name] as FieldNode.Fields, at + 1)
            return if (node[name] == null) {
                FieldNode.Fields(node.entries + Field(name, replacement))
            } else {
                FieldNode.Fields(node.entries.map { if (it.name == name) Field(name, replacement) else it })
            }
        }
        return set(content, 0)
    }
}
