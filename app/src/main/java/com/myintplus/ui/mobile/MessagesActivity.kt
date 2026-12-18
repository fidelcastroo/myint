package com.myintplus.ui.mobile

import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.dto.MessagingFormatter
import com.myintplus.dto.UnifiedMessageFeedItem
import com.myintplus.enums.NotificationChannelType
import com.myintplus.extension.toast
import com.myintplus.extension.toastError
import com.myintplus.handler.AdminPrivacy
import com.myintplus.handler.MessagingOpResult
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.SettingsChangeManager
import com.myintplus.handler.SupabaseMessagingManager
import com.myintplus.ui.mobile.base.BaseComponentActivity
import com.myintplus.ui.mobile.compose.IosBackHeader
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosGreen
import com.myintplus.ui.mobile.compose.IosOrange
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import kotlinx.coroutines.launch

class MessagesActivity : BaseComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NotificationChannelType.IN_APP_MESSAGES.notificationId)
        }
    }

    @Composable
    override fun ScreenContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val userEmail = remember { MmkvManager.getSignedInEmail().orEmpty() }

        var feed by remember { mutableStateOf(SupabaseMessagingManager.buildUnifiedFeed(userEmail)) }
        var isRefreshing by remember { mutableStateOf(false) }
        var isSending by remember { mutableStateOf(false) }
        var selectedCategory by remember { mutableStateOf("feedback") }
        var messageInput by remember { mutableStateOf("") }

        suspend fun refreshAndMarkRead() {
            isRefreshing = true
            try {
                val summary = SupabaseMessagingManager.syncAllForUser(context, postNotifications = false)
                if (summary.removedSelectedServer) {
                    LauncherManager.stopService(context)
                } else if (summary.updatedSelectedConnection) {
                    LauncherManager.restartService(context)
                }
                if (summary.serversChanged) {
                    SettingsChangeManager.makeSetupGroupTab()
                }
                SupabaseMessagingManager.markAllAsRead(userEmail)
                feed = SupabaseMessagingManager.buildUnifiedFeed(userEmail)
            } finally {
                isRefreshing = false
            }
        }

        LaunchedEffect(Unit) {
            refreshAndMarkRead()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            IosBackHeader(
                title = stringResource(R.string.title_messages),
                onBackClick = { finish() },
                actions = {
                    IconButton(
                        onClick = { scope.launch { refreshAndMarkRead() } },
                        enabled = !isRefreshing,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("messages_refresh_button")
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh_24dp),
                            contentDescription = stringResource(R.string.messages_refresh),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            )

            if (isRefreshing) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (feed.isEmpty() && !isRefreshing) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.messages_empty),
                            color = IosGray,
                            fontSize = 15.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(feed, key = { it.key }, contentType = { "message_item" }) { item ->
                            MessageFeedCard(item = item)
                        }
                    }
                }
            }

            val themeStyle = LocalMyintThemeStyle.current
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 1.dp, color = themeStyle.cardBorder)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.messages_composer_header),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            CategoryChip(
                                selected = selectedCategory == "feedback",
                                label = stringResource(R.string.messages_category_feedback),
                                onClick = { selectedCategory = "feedback" },
                                modifier = Modifier.testTag("messages_category_feedback")
                            )
                            CategoryChip(
                                selected = selectedCategory == "renewal",
                                label = stringResource(R.string.messages_category_request),
                                onClick = { selectedCategory = "renewal" },
                                modifier = Modifier.testTag("messages_category_request")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = messageInput,
                                onValueChange = { messageInput = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("messages_composer_input"),
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.messages_composer_hint),
                                        color = IosGray,
                                        fontSize = 14.sp
                                    )
                                },
                                maxLines = 4,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = themeStyle.cardBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    cursorColor = MaterialTheme.colorScheme.primary,
                                )
                            )

                            val sendTitle = if (selectedCategory == "renewal") {
                                stringResource(R.string.messages_category_request)
                            } else {
                                stringResource(R.string.messages_category_feedback)
                            }

                            Button(
                                onClick = {
                                    val cleanBody = messageInput.trim()
                                    if (cleanBody.isEmpty() || isSending) return@Button
                                    scope.launch {
                                        isSending = true
                                        try {
                                            when (
                                                val result = SupabaseMessagingManager.sendFeedbackOrRequest(
                                                    userEmail = userEmail,
                                                    title = sendTitle,
                                                    body = cleanBody,
                                                    category = selectedCategory,
                                                )
                                            ) {
                                                MessagingOpResult.Success -> {
                                                    messageInput = ""
                                                    context.toast(R.string.messages_sent_success)
                                                    refreshAndMarkRead()
                                                }

                                                is MessagingOpResult.Error -> {
                                                    context.toastError(result.message)
                                                }
                                            }
                                        } finally {
                                            isSending = false
                                        }
                                    }
                                },
                                enabled = !isSending && messageInput.isNotBlank() && userEmail.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    disabledContentColor = IosGray,
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 52.dp)
                                    .testTag("messages_send_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.messages_send),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val themeStyle = LocalMyintThemeStyle.current
    val accent = MaterialTheme.colorScheme.primary
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        },
        shape = RoundedCornerShape(10.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accent.copy(alpha = 0.22f),
            selectedLabelColor = accent,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            labelColor = IosGray,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = themeStyle.cardBorder,
            selectedBorderColor = accent,
        ),
        modifier = modifier
    )
}

@Composable
private fun MessageFeedCard(item: UnifiedMessageFeedItem) {
    val themeStyle = LocalMyintThemeStyle.current
    val accent = MaterialTheme.colorScheme.primary
    val safeSender = if (item.isFromCurrentUser) {
        item.senderLabel
    } else {
        AdminPrivacy.sanitizeSenderLabel(
            senderRole = if (item.senderLabel == AdminPrivacy.SENDER_SYSTEM) "system" else "admin",
            rawSender = item.senderLabel,
        )
    }
    val safeTitle = AdminPrivacy.maskSensitiveText(item.title)
    val safeBody = AdminPrivacy.maskSensitiveText(item.body)

    val badgeColor = when {
        item.category == "maintenance" -> IosOrange
        item.category == "admin_expiry" -> IosRed
        item.isAnnouncement -> accent
        item.category == "extension" ||
            item.category == "server_update" ||
            item.category == "server_bind" -> IosGreen
        item.category == "server_removed" -> IosRed
        item.isFromCurrentUser -> IosGray
        else -> accent
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = if (item.isUnread) accent else themeStyle.cardBorder
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = safeSender,
                    color = if (item.isFromCurrentUser) IosGray else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = item.badgeLabel,
                        color = badgeColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (item.timestampMillis > 0L) {
                    Text(
                        text = MessagingFormatter.formatTurkishDateTime(item.timestampMillis),
                        color = IosGray,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            if (safeTitle.isNotBlank()) {
                Text(
                    text = safeTitle,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (safeBody.isNotBlank()) {
                Text(
                    text = safeBody,
                    color = Color(0xFFE5E5EA),
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            }
        }
    }
}
