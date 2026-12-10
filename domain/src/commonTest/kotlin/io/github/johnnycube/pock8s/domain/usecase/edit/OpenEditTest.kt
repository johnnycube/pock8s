package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.WEB
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class OpenEditTest {
    private val h = EditHarness()

    @Test
    fun opensTheObjectAsTheGatewayReadsIt() = runTest {
        val read = base()
        h.edits().objects[WEB] = read
        assertSame(read, assertIs<EditOpening.Opened>(h.open(h.lab.id, WEB)).base)
    }

    @Test
    fun aCutObjectCannotBeEdited() = runTest {
        h.edits().objects[WEB] = base(truncated = true)
        assertEquals(EditOpening.Truncated, h.open(h.lab.id, WEB))
    }

    @Test
    fun anotherObjectThanAskedIsRefused() = runTest {
        val other = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
        h.edits().objects[other] = base(ref = WEB)
        assertEquals(EditOpening.Failed(KubeFailure.Changed(other)), h.open(h.lab.id, other))
    }

    @Test
    fun failuresPassThrough() = runTest {
        assertEquals(EditOpening.Failed(KubeFailure.NotFound(WEB)), h.open(h.lab.id, WEB))
        val forbidden = KubeFailure.Forbidden(AccessQuery("get", "apps", "deployments", name = "web"), "shop")
        h.edits().failure = forbidden
        assertEquals(EditOpening.Failed(forbidden), h.open(h.lab.id, WEB))
    }
}
