package com.myintplus.ui.mobile

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.myintplus.R
import com.myintplus.core.LauncherManager
import com.myintplus.extension.toast
import com.myintplus.handler.MmkvManager
import com.myintplus.service.InternetBlockVpnService
import com.myintplus.ui.mobile.base.BaseComponentActivity
import com.myintplus.ui.mobile.compose.IosBackHeader
import com.myintplus.ui.mobile.compose.IosRed
import com.myintplus.ui.mobile.compose.LocalMyintThemeStyle
import com.myintplus.util.AppIconFetcher
import com.myintplus.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

data class BlockerAppItem(
    val packageName: String,
    val label: String,
    val isLaunchable: Boolean,
)

class InternetBlockerActivity : BaseComponentActivity() {

    private var pendingPackagesToStart: List<String> = emptyList()

    private val requestVpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && pendingPackagesToStart.isNotEmpty()) {
                launchBlockerService(pendingPackagesToStart)
            }
            pendingPackagesToStart = emptyList()
        }

    private fun startBlockerWithPermissionCheck(packages: Collection<String>) {
        val sanitized = InternetBlockVpnService.sanitizeBlockedPackages(packages, packageName)
        if (sanitized.isEmpty()) {
            toast(R.string.blocker_no_apps_selected)
            return
        }
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            launchBlockerService(sanitized)
        } else {
            pendingPackagesToStart = sanitized
            requestVpnPermission.launch(prepareIntent)
        }
    }

    private fun launchBlockerService(sanitizedPackages: List<String>) {
        val intent = Intent(this, InternetBlockVpnService::class.java).apply {
            putStringArrayListExtra(
                InternetBlockVpnService.EXTRA_BLOCKED_PACKAGES,
                ArrayList(sanitizedPackages),
            )
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopBlockerService() {
        val intent = Intent(this, InternetBlockVpnService::class.java).apply {
            action = InternetBlockVpnService.ACTION_STOP
        }
        startService(intent)
    }

    @Composable
    override fun ScreenContent() {
        InternetBlockerScreen(
            onBackClick = { finish() },
            onStartOrUpdateBlocker = ::startBlockerWithPermissionCheck,
            onStopBlocker = ::stopBlockerService,
        )
    }
}

@Composable
private fun InternetBlockerScreen(
    onBackClick: () -> Unit,
    onStartOrUpdateBlocker: (Collection<String>) -> Unit,
    onStopBlocker: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val themeStyle = LocalMyintThemeStyle.current

    var isLoading by remember { mutableStateOf(true) }
    var allApps by remember { mutableStateOf<List<BlockerAppItem>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPackages by remember {
        mutableStateOf(
            InternetBlockVpnService.sanitizeBlockedPackages(
                MmkvManager.getInternetBlockerPackages(),
                context.packageName,
            ).toSet()
        )
    }
    var activeAppliedPackages by remember { mutableStateOf(selectedPackages) }
    var isBlockerRunning by remember { mutableStateOf(MmkvManager.isInternetBlockerRunning()) }
    var showVpnConflictDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = loadInstalledBlockerApps(context, selectedPackages)
        val installedSet = loaded.asSequence().map { it.packageName }.toSet()
        val prunedSelection = selectedPackages.intersect(installedSet)
        if (prunedSelection != selectedPackages) {
            selectedPackages = prunedSelection
            MmkvManager.setInternetBlockerPackages(prunedSelection)
        }
        allApps = loaded
        isLoading = false
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBlockerRunning = MmkvManager.isInternetBlockerRunning()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == InternetBlockVpnService.ACTION_STATE_CHANGED) {
                    val running = intent.getBooleanExtra(
                        InternetBlockVpnService.EXTRA_IS_RUNNING,
                        MmkvManager.isInternetBlockerRunning(),
                    )
                    isBlockerRunning = running
                    if (running) {
                        activeAppliedPackages = selectedPackages
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(InternetBlockVpnService.ACTION_STATE_CHANGED),
            Utils.receiverFlags(),
        )
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { AppIconFetcher.clearCache() }
        }
    }

    val filteredApps = remember(allApps, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            allApps
        } else {
            allApps.filter {
                it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }
    }

    val allVisibleSelected = remember(filteredApps, selectedPackages) {
        filteredApps.isNotEmpty() && filteredApps.all { it.packageName in selectedPackages }
    }

    fun updateSelection(next: Set<String>) {
        val sanitized = InternetBlockVpnService.sanitizeBlockedPackages(next, context.packageName).toSet()
        selectedPackages = sanitized
        MmkvManager.setInternetBlockerPackages(sanitized)
    }

    fun attemptStartBlocker() {
        if (!InternetBlockVpnService.shouldAllowBlockerStart(selectedPackages, context.packageName)) {
            context.toast(R.string.blocker_no_apps_selected)
            return
        }
        if (MmkvManager.isVpnCoreRunning()) {
            showVpnConflictDialog = true
            return
        }
        activeAppliedPackages = selectedPackages
        onStartOrUpdateBlocker(selectedPackages)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            IosBackHeader(
                title = stringResource(R.string.title_internet_blocker),
                onBackClick = onBackClick,
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = if (themeStyle.isThemed) themeStyle.cardBorder else Color(0xFF23252C),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    if (isBlockerRunning) {
                        if (selectedPackages != activeAppliedPackages && selectedPackages.isNotEmpty()) {
                            Button(
                                onClick = { attemptStartBlocker() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .testTag("blocker_update_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(
                                    text = stringResource(R.string.blocker_cta_update, selectedPackages.size),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Button(
                            onClick = {
                                onStopBlocker()
                                isBlockerRunning = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("blocker_stop_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = IosRed,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                text = stringResource(R.string.blocker_cta_stop),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        val hasSelection = selectedPackages.isNotEmpty()
                        Button(
                            onClick = { attemptStartBlocker() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("blocker_start_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasSelection) Color(0xFF2563EB) else Color(0xFF1F2430),
                                contentColor = if (hasSelection) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_airplane_block_24dp),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.blocker_cta_start, selectedPackages.size),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.blocker_search_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 15.sp,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search_24dp),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                painter = painterResource(android.R.drawable.ic_menu_close_clear_cancel),
                                contentDescription = stringResource(R.string.action_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = Color(0xFF2563EB),
                    unfocusedBorderColor = if (themeStyle.isThemed) themeStyle.cardBorder else Color(0xFF24262E),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("blocker_search_input"),
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                color = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    0.8.dp,
                    if (themeStyle.isThemed) themeStyle.cardBorder else Color(0xFF22242C),
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clickable(enabled = filteredApps.isNotEmpty()) {
                            val visiblePkgs = filteredApps.map { it.packageName }.toSet()
                            val next = if (allVisibleSelected) {
                                selectedPackages - visiblePkgs
                            } else {
                                selectedPackages + visiblePkgs
                            }
                            updateSelection(next)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.blocker_select_all),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = allVisibleSelected,
                        onCheckedChange = { checked ->
                            val visiblePkgs = filteredApps.map { it.packageName }.toSet()
                            val next = if (checked) {
                                selectedPackages + visiblePkgs
                            } else {
                                selectedPackages - visiblePkgs
                            }
                            updateSelection(next)
                        },
                        enabled = filteredApps.isNotEmpty(),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF2563EB),
                        ),
                        modifier = Modifier.testTag("blocker_select_all_switch"),
                    )
                }
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Color(0xFF2563EB))
                    }
                }

                filteredApps.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.blocker_empty_apps),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 15.sp,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = filteredApps,
                            key = { it.packageName },
                            contentType = { "blocker_app" },
                        ) { app ->
                            val isBlocked = app.packageName in selectedPackages
                            BlockerAppRow(
                                app = app,
                                isBlocked = isBlocked,
                                onToggle = { checked ->
                                    val next = if (checked) {
                                        selectedPackages + app.packageName
                                    } else {
                                        selectedPackages - app.packageName
                                    }
                                    updateSelection(next)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showVpnConflictDialog) {
        AlertDialog(
            onDismissRequest = { showVpnConflictDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.conflict_blocker_vs_vpn_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(text = stringResource(R.string.conflict_blocker_vs_vpn_message))
            },
            confirmButton = {
                Button(
                    onClick = {
                        showVpnConflictDialog = false
                        LauncherManager.stopService(context)
                        MmkvManager.setVpnCoreRunning(false)
                        coroutineScope.launch {
                            delay(350L)
                            activeAppliedPackages = selectedPackages
                            onStartOrUpdateBlocker(selectedPackages)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.testTag("conflict_blocker_confirm_button"),
                ) {
                    Text(stringResource(R.string.action_continue))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showVpnConflictDialog = false },
                    modifier = Modifier.testTag("conflict_blocker_cancel_button"),
                ) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun BlockerAppRow(
    app: BlockerAppItem,
    isBlocked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val themeStyle = LocalMyintThemeStyle.current
    val iconRequest = remember(app.packageName) {
        ImageRequest.Builder(context)
            .data("appicon:${app.packageName}")
            .size(AppIconFetcher.THUMBNAIL_PX, AppIconFetcher.THUMBNAIL_PX)
            .fetcherFactory(AppIconFetcher.Factory(context))
            .build()
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("blocker_app_row_${app.packageName}"),
        shape = RoundedCornerShape(14.dp),
        color = if (themeStyle.isThemed) themeStyle.cardBackground else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isBlocked) 1.dp else 0.7.dp,
            color = when {
                isBlocked -> Color(0xFF2563EB).copy(alpha = 0.65f)
                themeStyle.isThemed -> themeStyle.cardBorder
                else -> Color(0xFF20222A)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 68.dp)
                .clickable { onToggle(!isBlocked) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = iconRequest,
                contentDescription = app.label,
                contentScale = ContentScale.Fit,
                error = painterResource(R.drawable.ic_image_24dp),
                fallback = painterResource(R.drawable.ic_image_24dp),
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        if (isBlocked) R.string.blocker_status_blocked else R.string.blocker_status_open
                    ),
                    fontSize = 12.sp,
                    fontWeight = if (isBlocked) FontWeight.Medium else FontWeight.Normal,
                    color = if (isBlocked) Color(0xFFEF4444) else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = isBlocked,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFF2563EB),
                ),
                modifier = Modifier.testTag("blocker_app_switch_${app.packageName}"),
            )
        }
    }
}

private suspend fun loadInstalledBlockerApps(
    context: Context,
    previouslySelected: Set<String>,
): List<BlockerAppItem> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val selfPackage = context.packageName

    val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val launchablePackages = runCatching {
        pm.queryIntentActivities(launchIntent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }.getOrDefault(emptySet())

    val installed = runCatching {
        pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
    }.getOrDefault(emptyList())

    val collator = Collator.getInstance(Locale("tr", "TR")).apply {
        strength = Collator.PRIMARY
    }

    val seen = HashSet<String>()
    val items = ArrayList<BlockerAppItem>(installed.size)
    for (pkgInfo in installed) {
        val pkgName = pkgInfo.packageName ?: continue
        if (pkgName == selfPackage || !seen.add(pkgName)) continue
        val appInfo = pkgInfo.applicationInfo ?: continue
        val isLaunchable = pkgName in launchablePackages
        val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val requestsInternet = pkgInfo.requestedPermissions
            ?.contains(Manifest.permission.INTERNET) == true

        if (!isLaunchable && (isSystemApp || !requestsInternet) && pkgName !in previouslySelected) {
            continue
        }

        val label = runCatching { appInfo.loadLabel(pm).toString().trim() }
            .getOrDefault("")
            .ifEmpty { pkgName }

        items.add(
            BlockerAppItem(
                packageName = pkgName,
                label = label,
                isLaunchable = isLaunchable,
            )
        )
    }

    items.sortedWith { a, b ->
        collator.compare(a.label, b.label)
    }
}
