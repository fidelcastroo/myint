package com.myintplus.ui.tv.main

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.myintplus.R
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.ui.mobile.main.MainAction
import com.myintplus.ui.mobile.main.component.ServerRowUiModel
import com.myintplus.ui.tv.compose.TvActionDialog
import com.myintplus.ui.tv.compose.TvDeleteConfirmDialog

private enum class TvServerMenuOption(@StringRes val labelRes: Int) {
    MoveUp(R.string.action_move_up),
    MoveDown(R.string.action_move_down),
    Delete(R.string.action_delete),
}

private data class TvMenuTarget(val profile: ProfileItem, val origin: TvMainFocusTarget.Profile, val neighbor: String?)

private data class TvDeleteTarget(val name: String, val origin: TvMainFocusTarget.Profile, val neighbor: String?) {
    companion object {
        val Saver = listSaver<TvDeleteTarget?, String>(
            save = { target -> target?.let { listOf(it.name, it.origin.guid, checkNotNull(it.origin.action).name, it.neighbor.orEmpty()) }.orEmpty() },
            restore = { TvDeleteTarget(it[0], TvMainFocusTarget.Profile(it[1], ProfileRowAction.valueOf(it[2])), it[3].ifEmpty { null }) }
        )
    }
}

internal class TvMainDialogActions(
    val profileAction: (ProfileRowAction, ServerRowUiModel, String?) -> Unit
)

@Composable
internal fun TvMainDialogs(
    selectedGuid: String?,
    onAction: (MainAction) -> Unit,
    onRestoreFocus: (TvMainFocusTarget) -> Unit,
    content: @Composable (TvMainDialogActions) -> Unit
) {
    var menuTarget by remember { mutableStateOf<TvMenuTarget?>(null) }
    var deleteTarget by rememberSaveable(stateSaver = TvDeleteTarget.Saver) { mutableStateOf<TvDeleteTarget?>(null) }

    menuTarget?.let { target ->
        TvActionDialog(
            TvServerMenuOption.entries,
            { stringResource(it.labelRes) },
            { action ->
                menuTarget = null
                when (action) {
                    TvServerMenuOption.MoveUp -> {
                        onAction(MainAction.MoveServerStep(target.profile.subscriptionId, target.origin.guid, -1))
                        onRestoreFocus(target.origin)
                    }
                    TvServerMenuOption.MoveDown -> {
                        onAction(MainAction.MoveServerStep(target.profile.subscriptionId, target.origin.guid, 1))
                        onRestoreFocus(target.origin)
                    }
                    TvServerMenuOption.Delete -> {
                        deleteTarget = TvDeleteTarget(target.profile.remarks, target.origin, target.neighbor)
                    }
                }
            },
            {
                menuTarget = null
                onRestoreFocus(target.origin)
            }
        )
    }
    deleteTarget?.let { target ->
        fun close(confirmed: Boolean) {
            deleteTarget = null
            val origin = target.origin
            onRestoreFocus(if (confirmed && origin.guid != selectedGuid) TvMainFocusTarget.AfterRemoval(origin, target.neighbor) else origin)
            if (confirmed) onAction(MainAction.RemoveServer(origin.guid))
        }
        TvDeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_profile),
            itemName = target.name,
            onConfirm = { close(true) },
            onDismiss = { close(false) }
        )
    }

    content(TvMainDialogActions(
        profileAction = { action, row, neighbor ->
            val origin = TvMainFocusTarget.Profile(row.guid, action)
            when (action) {
                ProfileRowAction.More -> menuTarget = TvMenuTarget(row.profile, origin, neighbor)
                ProfileRowAction.Delete -> deleteTarget = TvDeleteTarget(row.remarks, origin, neighbor)
            }
        }
    ))
}
