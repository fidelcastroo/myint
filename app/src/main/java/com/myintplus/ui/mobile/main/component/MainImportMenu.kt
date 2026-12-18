package com.myintplus.ui.mobile.main.component

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.dto.entities.ProfileItem
import com.myintplus.ui.mobile.compose.AppDropdownMenuItems
import com.myintplus.ui.mobile.compose.IosCardDivider
import com.myintplus.ui.mobile.compose.IosGroupedCard
import com.myintplus.ui.mobile.compose.PreferenceGroupHeader
import com.myintplus.ui.mobile.compose.SelectListDialog
import com.myintplus.ui.mobile.main.MainAction

internal enum class ImportMenuAction(
    @StringRes val labelRes: Int,
    val action: MainAction,
    val testTag: String,
) {
    Clipboard(R.string.menu_item_import_config_clipboard, MainAction.ImportClipboard, "import_clipboard_option"),
    LocalFile(R.string.menu_item_import_config_local, MainAction.ImportConfigLocal, "import_local_file_option"),
}

private val importActions = ImportMenuAction.entries

enum class MainMoreMenuAction(@StringRes val labelRes: Int) {
    RestartService(R.string.title_service_restart),
    RefreshList(R.string.title_refresh_list),
}

internal enum class ServerMenuAction(
    @StringRes val labelRes: Int,
) {
    MoveUp(R.string.action_move_up),
    MoveDown(R.string.action_move_down),
    Delete(R.string.action_delete),
}

internal fun serverMenuActions(
    isComplexProfile: Boolean = false,
    includeManagementActions: Boolean = true,
): List<ServerMenuAction> = ServerMenuAction.entries

@Composable
fun ImportMenuContent(onAction: (MainAction) -> Unit) = AppDropdownMenuItems(
    items = importActions,
    labelRes = { it.labelRes },
    onSelected = { onAction(it.action) }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddConfigBottomSheet(
    onDismiss: () -> Unit,
    onAction: (MainAction) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF0A0A0B),
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF48484A))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = stringResource(R.string.title_add_config),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )

            PreferenceGroupHeader(title = stringResource(R.string.section_import))
            IosGroupedCard {
                importActions.forEachIndexed { index, item ->
                    SheetOptionRow(
                        label = stringResource(item.labelRes),
                        testTag = item.testTag,
                        onClick = {
                            onDismiss()
                            onAction(item.action)
                        }
                    )
                    if (index < importActions.lastIndex) {
                        IosCardDivider()
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SheetOptionRow(
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 16.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun MoreMenuContent(onSelected: (MainMoreMenuAction) -> Unit) = AppDropdownMenuItems(
    items = MainMoreMenuAction.entries,
    labelRes = { it.labelRes },
    onSelected = onSelected
)

@Composable
fun ShareMethodDialog(
    guid: String,
    profile: ProfileItem,
    groupId: String,
    onDismiss: () -> Unit,
    onAction: (MainAction) -> Unit,
    onRemove: (String, String) -> Unit,
) {
    val menuActions = serverMenuActions()
    SelectListDialog(
        options = menuActions,
        optionText = { stringResource(it.labelRes) },
        onSelected = { action ->
            onDismiss()
            action.dispatch(guid, profile, groupId, onAction, onRemove)
        },
        onDismiss = onDismiss
    )
}

internal fun ServerMenuAction.dispatch(
    guid: String,
    profile: ProfileItem,
    groupId: String,
    onAction: (MainAction) -> Unit,
    onRemove: (String, String) -> Unit,
) {
    when (this) {
        ServerMenuAction.MoveUp -> onAction(MainAction.MoveServerStep(groupId, guid, -1))
        ServerMenuAction.MoveDown -> onAction(MainAction.MoveServerStep(groupId, guid, 1))
        ServerMenuAction.Delete -> onRemove(guid, profile.remarks)
    }
}
