package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * A CRD's printer column may be called anything, `descriptor:Size` too. It must not be taken for the descriptor's
 * column Size, neither by a sort nor by a cell (A2 re-review, item 5).
 */
class TableColumnKeyTest {
    private val server = TableColumn("descriptor:Size", "string")
    private val serverPrefixed = TableColumn("server:Size", "string")
    private val descriptor = TableColumn("Size", "integer", source = ColumnSource.DESCRIPTOR)

    @Test
    fun aServerColumnNamedLikeADescriptorKeyHasAKeyOfItsOwn() {
        assertEquals("server:descriptor:Size", server.key)
        assertEquals("server:server:Size", serverPrefixed.key)
        assertEquals("descriptor:Size", descriptor.key)
        assertNotEquals(server.key, descriptor.key)

        val row = Fixtures.widgetRow("w").let {
            it.copy(cells = listOf(CellValue.Text("from the server"), CellValue.Text("also the server"), CellValue.Integer(3)))
        }
        val table = ResourceTable(Fixtures.widgets, listOf(server, serverPrefixed, descriptor), listOf(row))
        assertEquals(CellValue.Integer(3), table.cell(row, descriptor.key))
        assertEquals(CellValue.Text("from the server"), table.cell(row, server.key))
        assertEquals(CellValue.Text("also the server"), table.cell(row, serverPrefixed.key))
        assertEquals(listOf(0, 1, 2), listOf(server, serverPrefixed, descriptor).map { table.columnIndex(it.key) })
    }

    @Test
    fun anyOtherServerColumnKeepsItsNameAsKeySoSavedSortsStay() {
        assertEquals("Ready", TableColumn("Ready", "string").key)
        assertEquals("my:Size", TableColumn("my:Size", "string").key)
    }

    @Test
    fun aKeyNamesItsColumn() {
        for (column in listOf(server, serverPrefixed, descriptor, TableColumn("Ready", "string"))) {
            assertEquals(column.name, TableColumn.nameOf(column.key))
        }
    }
}
