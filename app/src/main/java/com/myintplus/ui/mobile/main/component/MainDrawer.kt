package com.myintplus.ui.mobile.main.component

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.testTag
import com.myintplus.R
import com.myintplus.handler.AdminPrivacy
import com.myintplus.ui.mobile.compose.IosCardDivider
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosGreen
import com.myintplus.ui.mobile.compose.IosGroupedCard
import com.myintplus.ui.mobile.compose.IosIndigo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.SelectedAppLogo
import com.myintplus.ui.mobile.compose.verticalScrollbar

enum class MainDestination(
    @DrawableRes val iconRes: Int,
    @StringRes val labelRes: Int,
    val badgeColor: Color,
    @StringRes val subtitleRes: Int? = null,
) {
    InternetBlocker(
        iconRes = R.drawable.ic_airplane_block_24dp,
        labelRes = R.string.title_internet_blocker,
        badgeColor = Color(0xFF2563EB),
        subtitleRes = R.string.drawer_internet_blocker_subtitle,
    ),
    Messages(R.drawable.ic_messages_24dp, R.string.title_messages, IosGreen),
    Settings(R.drawable.ic_settings_24dp, R.string.title_settings, IosGray),
    AdminPanel(R.drawable.ic_admin_panel_24dp, R.string.title_admin_panel, IosIndigo),
}

internal val primaryDrawerItems = listOf(
    MainDestination.InternetBlocker,
    MainDestination.Settings,
)

internal val secondaryDrawerItems: List<MainDestination> = emptyList()

internal val drawerItems = primaryDrawerItems + secondaryDrawerItems

@Composable
fun MainDrawerContent(
    drawerState: DrawerState,
    userEmail: String? = null,
    userDisplayName: String? = null,
    isAdmin: Boolean = false,
    unreadMessagesCount: Int = 0,
    onSignOut: () -> Unit = {},
    onUpdateDisplayName: (String) -> Unit = {},
    onNavigate: (MainDestination) -> Unit
) {
    val drawerScrollState = rememberScrollState()
    val maskedEmail = AdminPrivacy.maskProfileEmail(userEmail)
    val maskedDisplayName = AdminPrivacy.maskDisplayName(userDisplayName, userEmail)
    val showAdminItem = AdminPrivacy.isVerifiedAdmin(userEmail, isAdmin)
    var showEditNameDialog by remember { mutableStateOf(false) }
    var nameDraft by remember(maskedDisplayName) { mutableStateOf(maskedDisplayName) }
    if (showEditNameDialog) {
        AlertDialog(
            onDismissRequest = { showEditNameDialog = false },
            title = { Text(stringResource(R.string.display_name_edit_title)) },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.display_name_field_label)) },
                    placeholder = { Text(stringResource(R.string.display_name_field_hint)) },
                    modifier = Modifier.fillMaxWidth().testTag("drawer_display_name_input"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEditNameDialog = false
                        onUpdateDisplayName(nameDraft.trim())
                    },
                    modifier = Modifier.testTag("drawer_display_name_save_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditNameDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    ModalDrawerSheet(
        drawerState = drawerState,
        modifier = Modifier.fillMaxWidth(0.82f),
        drawerContainerColor = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(drawerScrollState)
                .verticalScrollbar(drawerScrollState)
                .padding(bottom = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                SelectedAppLogo(
                    contentDescriptionText = stringResource(R.string.app_name),
                    modifier = Modifier.size(72.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            if (maskedEmail.isNotBlank()) {
                IosGroupedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.drawer_account_signed_in),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (showAdminItem) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(IosIndigo.copy(alpha = 0.22f))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                        .testTag("drawer_admin_badge")
                                ) {
                                    Text(
                                        text = stringResource(R.string.drawer_admin_account_badge),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = IosIndigo,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (maskedDisplayName.isNotBlank()) {
                                        maskedDisplayName
                                    } else if (showAdminItem) {
                                        AdminPrivacy.SENDER_ADMIN
                                    } else {
                                        stringResource(R.string.drawer_account_fallback_title)
                                    },
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("drawer_account_display_name"),
                                )
                                if (!showAdminItem || maskedEmail != AdminPrivacy.MASKED_ADMIN_ACCOUNT) {
                                    Text(
                                        text = maskedEmail,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (!showAdminItem) {
                                IconButton(
                                    onClick = {
                                        nameDraft = maskedDisplayName
                                        showEditNameDialog = true
                                    },
                                    modifier = Modifier.testTag("drawer_edit_display_name_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_edit_24dp),
                                        contentDescription = stringResource(R.string.display_name_edit_title),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                    IosCardDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable { onSignOut() }
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                            .testTag("logout_button"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(IosRed),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(android.R.drawable.ic_lock_power_off),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = stringResource(R.string.drawer_sign_out),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = IosRed
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            DrawerCardGroup(
                items = primaryDrawerItems,
                unreadMessagesCount = unreadMessagesCount,
                onNavigate = onNavigate,
            )
            if (showAdminItem) {
                Spacer(modifier = Modifier.height(16.dp))
                DrawerCardGroup(
                    items = listOf(MainDestination.AdminPanel),
                    unreadMessagesCount = 0,
                    onNavigate = onNavigate,
                )
            }
        }
    }
}

@Composable
private fun DrawerCardGroup(
    items: List<MainDestination>,
    unreadMessagesCount: Int,
    onNavigate: (MainDestination) -> Unit
) {
    IosGroupedCard {
        items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 54.dp)
                    .clickable { onNavigate(item) }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("drawer_item_${item.name.lowercase()}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(item.badgeColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(item.iconRes),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(item.labelRes),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    item.subtitleRes?.let { subRes ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(subRes),
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (item == MainDestination.Messages && unreadMessagesCount > 0) {
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
                            .clip(CircleShape)
                            .background(IosRed)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (unreadMessagesCount > 99) "99+" else unreadMessagesCount.toString(),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right_24dp),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (index < items.lastIndex) {
                IosCardDivider(modifier = Modifier.padding(start = 64.dp))
            }
        }
    }
}
