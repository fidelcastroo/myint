package com.myintplus.ui.main

import com.myintplus.ui.mobile.main.MainAction
import com.myintplus.ui.mobile.main.component.ImportMenuAction
import com.myintplus.ui.mobile.main.component.MainMoreMenuAction
import com.myintplus.ui.mobile.main.component.ServerMenuAction
import com.myintplus.ui.mobile.main.component.serverMenuActions
import com.myintplus.ui.tv.main.tvMoreMenuActions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MainImportMenuTest {

    @Test
    fun configImportMenuContainsOnlyClipboardAndLocalFile() {
        assertEquals(
            listOf(ImportMenuAction.Clipboard, ImportMenuAction.LocalFile),
            ImportMenuAction.entries
        )
        assertEquals(
            listOf(MainAction.ImportClipboard, MainAction.ImportConfigLocal),
            ImportMenuAction.entries.map { it.action }
        )
    }

    @Test
    fun tvMoreMenuLeavesRestartToTheToolbarAndKeepsRefreshList() {
        assertEquals(listOf(MainMoreMenuAction.RestartService),
            MainMoreMenuAction.entries - tvMoreMenuActions.toSet())
        assertEquals(listOf(MainMoreMenuAction.RefreshList), tvMoreMenuActions)
    }

    @Test
    fun userServerMenuContainsOnlyMoveAndDeleteActions() {
        val expected = listOf(
            ServerMenuAction.MoveUp,
            ServerMenuAction.MoveDown,
            ServerMenuAction.Delete,
        )
        assertEquals(expected, serverMenuActions(isComplexProfile = false, includeManagementActions = false))
        assertEquals(expected, serverMenuActions(isComplexProfile = false, includeManagementActions = true))
        assertEquals(expected, serverMenuActions(isComplexProfile = true, includeManagementActions = true))
    }
}
