package com.myintplus.ui.mobile

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.myintplus.AppConfig
import com.myintplus.BuildConfig
import com.myintplus.R
import com.myintplus.extension.toast
import com.myintplus.handler.AppIconManager
import com.myintplus.handler.CacheCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.myintplus.handler.MmkvManager
import com.myintplus.handler.MmkvManager.rememberMmkvBool
import com.myintplus.handler.SettingsChangeManager
import com.myintplus.ui.mobile.base.BaseComponentActivity
import com.myintplus.ui.mobile.compose.AppIconGallerySection
import com.myintplus.ui.mobile.compose.IosBackHeader
import com.myintplus.ui.mobile.compose.IosCardDivider
import com.myintplus.ui.mobile.compose.IosGray
import com.myintplus.ui.mobile.compose.IosGroupedCard
import com.myintplus.ui.mobile.compose.NavigationBarsSpacer
import com.myintplus.ui.mobile.compose.PreferenceGroupHeader
import com.myintplus.ui.mobile.compose.SettingsMenuItem
import com.myintplus.ui.mobile.compose.SettingsSwitchItem
import com.myintplus.ui.mobile.compose.ThemeEngine
import com.myintplus.ui.mobile.compose.UiThemeGallerySection
import com.myintplus.ui.mobile.compose.verticalScrollbar
import com.myintplus.vm.SettingsViewModel
import kotlinx.coroutines.launch

class SettingsActivity : BaseComponentActivity() {

    private val viewModel: SettingsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.refreshBatteryOptimizationState()
                viewModel.refreshLocalProxyState()
                viewModel.refreshMtuState()
            }
        }
    }

    @Composable
    override fun ScreenContent() {
        SettingsScreen(
            viewModel = viewModel,
            onBackClick = { finish() },
            onSupportClicked = { viewModel.openModeHelp(this) },
            onIgnoreBatteryOptimizationClicked = { viewModel.requestIgnoreBatteryOptimizations(this) },
            onMtuSelectionClicked = {
                startActivity(Intent(this, MtuSelectionActivity::class.java))
            }
        )
    }
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBackClick: () -> Unit,
    onSupportClicked: () -> Unit,
    onIgnoreBatteryOptimizationClicked: () -> Unit,
    onMtuSelectionClicked: () -> Unit
) {
    val mainScrollState = rememberScrollState()

    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val isIgnoringBatteryOptimizations by viewModel.isIgnoringBatteryOptimizations.collectAsStateWithLifecycle()
    val localLanIp by viewModel.localLanIp.collectAsStateWithLifecycle()
    val socksPort by viewModel.socksPort.collectAsStateWithLifecycle()
    val httpPort by viewModel.httpPort.collectAsStateWithLifecycle()
    val mtuSummary by viewModel.mtuSummary.collectAsStateWithLifecycle()
    val selectedIcon by AppIconManager.selectedIcon.collectAsStateWithLifecycle()
    val selectedTheme by ThemeEngine.selectedTheme.collectAsStateWithLifecycle()

    var allowLanEnabled by rememberMmkvBool(AppConfig.PREF_ALLOW_LAN, false)
    var socksUdpEnabled by rememberMmkvBool(AppConfig.PREF_SOCKS_ENABLE_UDP, AppConfig.DEFAULT_SOCKS_ENABLE_UDP)
    var keepAliveWakeLock by rememberMmkvBool(AppConfig.PREF_SOCKS_KEEP_ALIVE_WAKELOCK, true)
    var tcpFastOpen by rememberMmkvBool(AppConfig.PREF_TCP_FAST_OPEN, false)
    var mux by rememberMmkvBool(AppConfig.PREF_MUX_ENABLED, false)
    var fragment by rememberMmkvBool(AppConfig.PREF_FRAGMENT_ENABLED, false)
    var ipv6Enabled by rememberMmkvBool(AppConfig.PREF_IPV6_ENABLED, false)
    var hideVpnIcon by rememberMmkvBool(AppConfig.PREF_HIDE_VPN_ICON, false)
    var autoReconnect by rememberMmkvBool(AppConfig.PREF_AUTO_RECONNECT, false)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column {
                IosBackHeader(
                    title = stringResource(R.string.title_settings),
                    onBackClick = onBackClick
                )
                AnimatedVisibility(
                    visible = isLoading,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScrollbar(mainScrollState)
                .verticalScroll(mainScrollState)
        ) {
            PreferenceGroupHeader(title = stringResource(R.string.title_local_proxy_section))
            IosGroupedCard {
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_allow_lan),
                    summary = stringResource(R.string.summary_pref_allow_lan),
                    checked = allowLanEnabled,
                    modifier = Modifier.testTag("allow_lan_toggle"),
                    onCheckedChange = { enabled ->
                        allowLanEnabled = enabled
                        viewModel.onAllowLanToggled(enabled)
                    }
                )
                IosCardDivider()
                LocalProxyEndpointsBox(
                    allowLanEnabled = allowLanEnabled,
                    localLanIp = localLanIp,
                    socksPort = socksPort,
                    httpPort = httpPort,
                    onRefreshIp = { viewModel.refreshLocalProxyState() },
                    onCopyValue = { label, value -> viewModel.copyProxyValue(label, value) }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_local_proxy_socks_udp),
                    summary = stringResource(R.string.summary_local_proxy_socks_udp),
                    checked = socksUdpEnabled,
                    modifier = Modifier.testTag("socks_udp_toggle"),
                    onCheckedChange = { enabled ->
                        socksUdpEnabled = enabled
                        viewModel.onSocksUdpToggled(enabled)
                    }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_socks_wakelock),
                    summary = stringResource(R.string.summary_pref_socks_wakelock),
                    checked = keepAliveWakeLock,
                    modifier = Modifier.testTag("socks_wakelock_toggle"),
                    onCheckedChange = { enabled ->
                        keepAliveWakeLock = enabled
                        viewModel.onKeepAliveWakeLockToggled(enabled)
                    }
                )
            }

            PreferenceGroupHeader(title = stringResource(R.string.title_connection_optimization))
            IosGroupedCard {
                SettingsMenuItem(
                    title = stringResource(R.string.title_mtu_selection),
                    subtitle = stringResource(R.string.summary_mtu_selection),
                    valueText = mtuSummary,
                    modifier = Modifier.testTag("mtu_selection_row"),
                    onClick = onMtuSelectionClicked
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_tcp_fast_open),
                    summary = stringResource(R.string.summary_pref_tcp_fast_open),
                    checked = tcpFastOpen,
                    modifier = Modifier.testTag("tcp_fast_open_toggle"),
                    onCheckedChange = { enabled ->
                        tcpFastOpen = enabled
                        MmkvManager.encodeSettings(AppConfig.PREF_TCP_FAST_OPEN, enabled)
                        SettingsChangeManager.makeRestartService()
                    }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_mux_enabled),
                    summary = stringResource(R.string.summary_pref_mux_enabled),
                    checked = mux,
                    modifier = Modifier.testTag("mux_toggle"),
                    onCheckedChange = { enabled ->
                        mux = enabled
                        MmkvManager.encodeSettings(AppConfig.PREF_MUX_ENABLED, enabled)
                        if (enabled) {
                            MmkvManager.encodeSettings(AppConfig.PREF_MUX_CONCURRENCY, "8")
                            MmkvManager.encodeSettings(
                                AppConfig.PREF_MUX_XUDP_CONCURRENCY,
                                AppConfig.DEFAULT_MUX_XUDP_CONCURRENCY
                            )
                            MmkvManager.encodeSettings(AppConfig.PREF_MUX_XUDP_QUIC, "reject")
                        }
                        SettingsChangeManager.makeRestartService()
                    }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_fragment_enabled),
                    summary = stringResource(R.string.summary_pref_fragment_enabled),
                    checked = fragment,
                    modifier = Modifier.testTag("fragment_toggle"),
                    onCheckedChange = { enabled ->
                        fragment = enabled
                        MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_ENABLED, enabled)
                        if (enabled) {
                            MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_PACKETS, "tlshello")
                            MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_LENGTH, "50-100")
                            MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_INTERVAL, "10-20")
                            MmkvManager.encodeSettings(AppConfig.PREF_FRAGMENT_MAXSPLIT, "10")
                        }
                        SettingsChangeManager.makeRestartService()
                    }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_ipv6_enabled),
                    summary = stringResource(R.string.summary_pref_ipv6_enabled),
                    checked = ipv6Enabled,
                    modifier = Modifier.testTag("ipv6_toggle"),
                    onCheckedChange = { enabled ->
                        ipv6Enabled = enabled
                        MmkvManager.encodeSettings(AppConfig.PREF_IPV6_ENABLED, enabled)
                        SettingsChangeManager.makeRestartService()
                    }
                )
                IosCardDivider()
                SettingsMenuItem(
                    title = stringResource(R.string.title_battery_optimization),
                    subtitle = if (isIgnoringBatteryOptimizations) {
                        stringResource(R.string.summary_battery_optimization_exempt)
                    } else {
                        stringResource(R.string.summary_battery_optimization_needed)
                    },
                    valueText = if (isIgnoringBatteryOptimizations) {
                        stringResource(R.string.battery_status_exempt)
                    } else {
                        stringResource(R.string.battery_status_restricted)
                    },
                    modifier = Modifier.testTag("battery_optimization_row"),
                    onClick = onIgnoreBatteryOptimizationClicked
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_hide_vpn_icon),
                    summary = stringResource(R.string.summary_pref_hide_vpn_icon),
                    checked = hideVpnIcon,
                    modifier = Modifier.testTag("hide_vpn_icon_toggle"),
                    onCheckedChange = { enabled ->
                        hideVpnIcon = enabled
                        viewModel.onHideVpnIconToggled(enabled)
                    }
                )
                IosCardDivider()
                SettingsSwitchItem(
                    title = stringResource(R.string.title_pref_auto_reconnect),
                    summary = stringResource(R.string.summary_pref_auto_reconnect),
                    checked = autoReconnect,
                    modifier = Modifier.testTag("auto_reconnect_toggle"),
                    onCheckedChange = { enabled ->
                        autoReconnect = enabled
                        com.myintplus.handler.AutoReconnectController.setEnabled(enabled)
                    }
                )
                if (autoReconnect) {
                    Text(
                        text = stringResource(R.string.note_pref_auto_reconnect_battery),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            .testTag("auto_reconnect_battery_note"),
                    )
                }
            }

            PreferenceGroupHeader(title = stringResource(R.string.title_app_icon_section))
            IosGroupedCard {
                AppIconGallerySection(selectedIcon = selectedIcon)
            }

            PreferenceGroupHeader(title = stringResource(R.string.title_ui_theme_section))
            IosGroupedCard {
                UiThemeGallerySection(selectedTheme = selectedTheme)
            }

            StorageCacheSection()

            PreferenceGroupHeader(title = stringResource(R.string.title_support_section))
            IosGroupedCard {
                SettingsMenuItem(
                    title = stringResource(R.string.title_mode_help),
                    subtitle = stringResource(R.string.summary_mode_help_whatsapp),
                    modifier = Modifier.testTag("support_whatsapp_row"),
                    onClick = onSupportClicked
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                com.myintplus.ui.mobile.compose.SelectedAppLogo(
                    contentDescriptionText = stringResource(R.string.app_name),
                    modifier = Modifier.size(48.dp).padding(bottom = 6.dp),
                )
                Text(
                    text = stringResource(R.string.developer_credit_label),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = IosGray,
                    modifier = Modifier.testTag("developer_credit_text")
                )
                Text(
                    text = stringResource(R.string.app_version_footer_format, BuildConfig.VERSION_NAME),
                    fontSize = 11.5.sp,
                    color = IosGray.copy(alpha = 0.78f),
                    modifier = Modifier.testTag("app_version_footer_text")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            NavigationBarsSpacer()
        }
    }
}

@Composable
private fun LocalProxyEndpointsBox(
    allowLanEnabled: Boolean,
    localLanIp: String?,
    socksPort: Int,
    httpPort: Int,
    onRefreshIp: () -> Unit,
    onCopyValue: (label: String, value: String) -> Unit
) {
    val activeIp = if (allowLanEnabled) localLanIp else AppConfig.LOOPBACK
    val ipDisplayText = when {
        !allowLanEnabled -> stringResource(R.string.local_proxy_loopback_note)
        !localLanIp.isNullOrBlank() -> localLanIp
        else -> stringResource(R.string.local_proxy_ip_unavailable)
    }
    val addressLabel = stringResource(R.string.local_proxy_address_header)
    val socksLabel = stringResource(R.string.local_proxy_socks5_label)
    val httpLabel = stringResource(R.string.local_proxy_http_label)
    val copyAction = stringResource(R.string.local_proxy_copy_action)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("local_proxy_endpoints_box"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = addressLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = ipDisplayText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("local_proxy_ip_text")
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onRefreshIp,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("refresh_lan_ip_button")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh_24dp),
                        contentDescription = stringResource(R.string.acc_refresh_lan_ip),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (!activeIp.isNullOrBlank()) {
                    IconButton(
                        onClick = { onCopyValue(addressLabel, activeIp) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("copy_lan_ip_button")
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = "$copyAction $addressLabel",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ProxyPortChip(
                label = socksLabel,
                port = socksPort,
                copyDescription = "$copyAction $socksLabel",
                modifier = Modifier
                    .weight(1f)
                    .testTag("copy_socks_port_button"),
                onClick = { onCopyValue(socksLabel, socksPort.toString()) }
            )
            ProxyPortChip(
                label = httpLabel,
                port = httpPort,
                copyDescription = "$copyAction $httpLabel",
                modifier = Modifier
                    .weight(1f)
                    .testTag("copy_http_port_button"),
                onClick = { onCopyValue(httpLabel, httpPort.toString()) }
            )
        }
    }
}

@Composable
private fun ProxyPortChip(
    label: String,
    port: Int,
    copyDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = port.toString(),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = copyDescription,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun StorageCacheSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var isClearing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        cacheBytes = withContext(Dispatchers.IO) {
            CacheCleaner.calculateCacheSizeBytes(context)
        }
    }

    PreferenceGroupHeader(title = stringResource(R.string.title_storage_section))
    IosGroupedCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFFFA500)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete_24dp),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.storage_cache_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.storage_cache_subtitle),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = CacheCleaner.formatCacheSizeTr(cacheBytes),
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.testTag("storage_cache_size_text"),
            )
        }
        IosCardDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 50.dp)
                .clickable(
                    enabled = !isClearing,
                    role = Role.Button,
                    onClick = {
                        isClearing = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                CacheCleaner.clearAppCache(context)
                            }
                            cacheBytes = result.remainingBytes
                            isClearing = false
                            val msg = if (result.clearedBytes > 0L) {
                                context.getString(R.string.storage_cache_cleared_toast)
                            } else {
                                context.getString(R.string.storage_cache_already_clean_toast)
                            }
                            context.toast(msg)
                        }
                    },
                )
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("storage_clear_cache_button"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(
                    if (isClearing) R.string.storage_cache_clearing else R.string.storage_cache_clear_action
                ),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isClearing) IosGray else Color(0xFF0A84FF),
                maxLines = 1,
            )
        }
    }
    Text(
        text = stringResource(R.string.storage_cache_footer_note),
        fontSize = 12.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
    )
}
