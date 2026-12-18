package com.myintplus.ui.mobile

import android.os.Bundle
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.myintplus.AppConfig
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.MtuPreset
import com.myintplus.handler.MtuResolver
import com.myintplus.ui.mobile.base.BaseComponentActivity
import com.myintplus.ui.mobile.compose.NavigationBarsSpacer

private val MtuScreenBg = Color(0xFF09111A)
private val MtuCardBg = Color(0xFF0F1B26)
private val MtuCardSelectedBg = Color(0xFF132230)
private val MtuBorderDefault = Color(0xFF1E3246)
private val MtuBorderSelected = Color(0xFF22D3EE)
private val MtuMutedText = Color(0xFF94A3B8)
private val MtuPillOffBg = Color(0xFF1E293B)
private val MtuPillOnBg = Color(0xFF0E3240)

class MtuSelectionActivity : BaseComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        MtuSelectionScreen(onBackClick = { finish() })
    }
}

@Composable
fun MtuSelectionScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scrollState = rememberScrollState()

    var selectedPreset by remember { mutableStateOf(MtuResolver.getSelectedPreset()) }
    var customMtu by remember { mutableIntStateOf(MtuResolver.getCustomMtu()) }
    var effectiveMtu by remember {
        mutableIntStateOf(
            MtuResolver.resolveEffectiveMtu(
                context = context,
                preset = selectedPreset,
                customMtu = customMtu
            )
        )
    }
    var muxEnabled by remember {
        mutableStateOf(MmkvManager.decodeSettingsBool(AppConfig.PREF_MUX_ENABLED, false))
    }
    var showCustomDialog by remember { mutableStateOf(false) }

    fun refreshState() {
        val preset = MtuResolver.getSelectedPreset()
        val custom = MtuResolver.getCustomMtu()
        selectedPreset = preset
        customMtu = custom
        effectiveMtu = MtuResolver.resolveEffectiveMtu(
            context = context,
            preset = preset,
            customMtu = custom
        )
        muxEnabled = MmkvManager.decodeSettingsBool(AppConfig.PREF_MUX_ENABLED, false)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun selectPreset(preset: MtuPreset) {
        if (preset == MtuPreset.CUSTOM) {
            showCustomDialog = true
            return
        }
        MtuResolver.savePreset(preset)
        refreshState()
        LauncherManager.restartService(context)
    }

    Scaffold(
        containerColor = MtuScreenBg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MtuTopHeader(
                title = stringResource(R.string.title_mtu_selection),
                onBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MtuScreenBg)
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mtu_summary_card"),
                    shape = RoundedCornerShape(18.dp),
                    color = MtuCardBg,
                    border = BorderStroke(1.dp, MtuBorderDefault)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.mtu_current_label),
                                color = MtuMutedText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = effectiveMtu.toString(),
                                color = Color.White,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.testTag("mtu_current_value")
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (muxEnabled) MtuPillOnBg else MtuPillOffBg,
                            border = BorderStroke(
                                1.dp,
                                if (muxEnabled) MtuBorderSelected.copy(alpha = 0.6f) else Color(0xFF334155)
                            ),
                            modifier = Modifier.testTag("mtu_mux_badge")
                        ) {
                            Text(
                                text = stringResource(
                                    if (muxEnabled) R.string.mtu_mux_on else R.string.mtu_mux_off
                                ),
                                color = if (muxEnabled) MtuBorderSelected else MtuMutedText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = stringResource(R.string.mtu_presets_header),
                    color = MtuMutedText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MtuPresetCard(
                        title = stringResource(R.string.mtu_preset_auto),
                        subtitle = stringResource(R.string.mtu_preset_auto_sub),
                        selected = selectedPreset == MtuPreset.AUTO,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mtu_card_auto"),
                        onClick = { selectPreset(MtuPreset.AUTO) }
                    )
                    MtuPresetCard(
                        title = stringResource(R.string.mtu_preset_compatible),
                        subtitle = AppConfig.VPN_MTU_COMPATIBLE.toString(),
                        selected = selectedPreset == MtuPreset.COMPATIBLE,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mtu_card_compatible"),
                        onClick = { selectPreset(MtuPreset.COMPATIBLE) }
                    )
                    MtuPresetCard(
                        title = stringResource(R.string.mtu_preset_standard),
                        subtitle = AppConfig.VPN_MTU_STANDARD.toString(),
                        selected = selectedPreset == MtuPreset.STANDARD,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mtu_card_standard"),
                        onClick = { selectPreset(MtuPreset.STANDARD) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MtuPresetCard(
                        title = stringResource(R.string.mtu_preset_high),
                        subtitle = AppConfig.VPN_MTU_HIGH.toString(),
                        selected = selectedPreset == MtuPreset.HIGH,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mtu_card_high"),
                        onClick = { selectPreset(MtuPreset.HIGH) }
                    )
                    MtuPresetCard(
                        title = stringResource(R.string.mtu_preset_custom),
                        subtitle = customMtu.toString(),
                        selected = selectedPreset == MtuPreset.CUSTOM,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mtu_card_custom"),
                        onClick = { selectPreset(MtuPreset.CUSTOM) }
                    )
                    Spacer(modifier = Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(28.dp))
                NavigationBarsSpacer()
            }
        }
    }

    if (showCustomDialog) {
        CustomMtuDialog(
            initialValue = customMtu,
            onDismiss = { showCustomDialog = false },
            onSave = { parsedMtu ->
                MtuResolver.saveCustomMtu(parsedMtu)
                refreshState()
                showCustomDialog = false
                LauncherManager.restartService(context)
            }
        )
    }
}

@Composable
private fun MtuTopHeader(
    title: String,
    onBackClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MtuScreenBg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 6.dp, bottom = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onBackClick)
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .testTag("mtu_back_button"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left_24dp),
                    contentDescription = stringResource(R.string.acc_back),
                    tint = MtuBorderSelected,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = stringResource(R.string.action_back),
                    color = MtuBorderSelected,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Normal
                )
            }
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun MtuPresetCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 96.dp)
            .clip(shape)
            .clickable(role = Role.RadioButton, onClick = onClick),
        shape = shape,
        color = if (selected) MtuCardSelectedBg else MtuCardBg,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MtuBorderSelected else MtuBorderDefault
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                color = MtuMutedText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CustomMtuDialog(
    initialValue: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    var inputText by remember(initialValue) { mutableStateOf(initialValue.toString()) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MtuCardBg,
        titleContentColor = Color.White,
        textContentColor = Color.White,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                text = stringResource(R.string.mtu_custom_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { updated ->
                        inputText = updated.filter { it.isDigit() }
                        if (isError) isError = false
                    },
                    singleLine = true,
                    isError = isError,
                    label = {
                        Text(
                            text = stringResource(R.string.mtu_custom_dialog_hint),
                            fontSize = 12.sp
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = MtuBorderSelected,
                        unfocusedBorderColor = MtuBorderDefault,
                        focusedLabelColor = MtuBorderSelected,
                        unfocusedLabelColor = MtuMutedText,
                        errorBorderColor = MaterialTheme.colorScheme.error,
                        cursorColor = MtuBorderSelected
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mtu_custom_input")
                )
                if (isError) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.mtu_custom_dialog_error),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("mtu_custom_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = inputText.trim().toIntOrNull()
                    if (parsed == null || parsed !in AppConfig.VPN_MTU_MIN..AppConfig.VPN_MTU_MAX) {
                        isError = true
                    } else {
                        onSave(parsed)
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MtuBorderSelected,
                    contentColor = MtuScreenBg
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mtu_custom_save_button")
            ) {
                Text(
                    text = stringResource(R.string.action_save),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mtu_custom_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = MtuMutedText
                )
            }
        }
    )
}
