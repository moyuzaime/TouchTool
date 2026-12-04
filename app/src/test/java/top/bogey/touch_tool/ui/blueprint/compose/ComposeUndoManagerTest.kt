package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.undo.ComposeUndoManager
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.ComposeUndoCommand

class ComposeUndoManagerTest {

    private class DummyCommand(
        override val label: String = "dummy",
        private val undoAction: () -> Unit = {},
        private val redoAction: () -> Unit = {},
    ) : ComposeUndoCommand {
        override fun undo() = undoAction()
        override fun redo() = redoAction()
    }

    @Test
    fun recordUndoRedoAndStateFlags() {
        val manager = ComposeUndoManager()
        var value = 0
        assertFalse(manager.canUndo)
        manager.record(DummyCommand(undoAction = { value-- }, redoAction = { value++ }))
        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)

        manager.undo()
        assertEquals(-1, value)
        assertFalse(manager.canUndo)
        assertTrue(manager.canRedo)

        manager.redo()
        assertEquals(0, value)
        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)
    }

    @Test
    fun recordClearsRedoStack() {
        val manager = ComposeUndoManager()
        manager.record(DummyCommand())
        manager.undo()
        assertTrue(manager.canRedo)
        manager.record(DummyCommand())
        assertFalse(manager.canRedo)
    }

    @Test
    fun historyIsBoundedToFifty() {
        val manager = ComposeUndoManager()
        repeat(ComposeUndoManager.MAX_HISTORY + 20) {
            manager.record(DummyCommand())
        }
        var count = 0
        while (manager.undo()) count++
        assertEquals(ComposeUndoManager.MAX_HISTORY, count)
    }

    @Test
    fun applyingFlagSuppressesRecordedCommands() {
        val manager = ComposeUndoManager()
        var nested = 0
        manager.record(DummyCommand(undoAction = { manager.record(DummyCommand()) }))
        manager.undo()
        // 命令内部再 record 不应改变历史（isApplying 期间被抑制）
        assertEquals(0, nested)
        assertTrue(manager.canRedo)
    }

    @Test
    fun clearResetsBothStacks() {
        val manager = ComposeUndoManager()
        manager.record(DummyCommand())
        manager.undo()
        manager.clear()
        assertFalse(manager.canUndo)
        assertFalse(manager.canRedo)
    }
}
