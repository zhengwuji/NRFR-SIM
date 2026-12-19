package com.github.nrfr.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.data.CarrierFeatureFlags
import com.github.nrfr.data.CountryPresets
import com.github.nrfr.data.OverrideStore
import com.github.nrfr.data.PresetCarriers
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.manager.DiagnosticReport
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.PersistenceMode
import com.github.nrfr.model.SimCardInfo
import com.github.nrfr.service.ShortcutHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REFRESH_INTERVAL_MS = 200L
private const val REFRESH_TIMEOUT_MS = 2500L
private const val ROOT_REFRESH_INTERVAL_MS = 600L
private const val ROOT_REFRESH_MAX_ATTEMPTS = 3

private enum class WorkingAction {
    NONE,
    SAVING,
    RESETTING
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    activeBackend: ActiveBackend,
    canSwitchBackend: Boolean,
    onSwitchBackend: () -> Unit,
    onShowAbout: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var simCards by remember { mutableStateOf<List<SimCardInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedSlot by remember { mutableStateOf<Int?>(null) }

    val selectedSimCard = remember(simCards, selectedSlot) {
        simCards.find { it.slot == selectedSlot } ?: simCards.firstOrNull()
    }

    // 表单状态
    var selectedCountryCode by remember { mutableStateOf("") }
    var customCountryCode by remember { mutableStateOf("") }
    var isCustomCountryCode by remember { mutableStateOf(false) }
    var selectedCarrier by remember { mutableStateOf<PresetCarriers.CarrierPreset?>(null) }
    var customCarrierName by remember { mutableStateOf("") }
    var selectedFeatures by remember { mutableStateOf<Set<String>>(emptySet()) }
    var customEntries by remember { mutableStateOf<List<ConfigEntry>>(emptyList()) }
    var mergeExisting by remember { mutableStateOf(true) }

    // 弹窗与折叠状态
    var isSimCardMenuExpanded by remember { mutableStateOf(false) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var showCarrierPicker by remember { mutableStateOf(false) }
    var showProfilesDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var expertDialogInitialTab by remember { mutableStateOf<Int?>(null) }
    var isAdvancedExpanded by remember { mutableStateOf(false) }
    var isRefreshingCarrierConfig by remember { mutableStateOf(false) }

    var workingAction by remember { mutableStateOf(WorkingAction.NONE) }
    var lastHydratedSubId by remember { mutableStateOf<Int?>(null) }

    fun hydrateFormFromCard(card: SimCardInfo) {
        val stored = OverrideStore.load(context, card.subId)
        val country = (card.currentConfig[SimCardInfo.Key.COUNTRY_CODE] ?: stored.countryCode)
            .uppercase()
        if (country.isBlank()) {
            selectedCountryCode = ""
            customCountryCode = ""
            isCustomCountryCode = false
        } else if (CountryPresets.findByCode(country) != null) {
            selectedCountryCode = country
            customCountryCode = ""
            isCustomCountryCode = false
        } else {
            selectedCountryCode = country
            customCountryCode = country
            isCustomCountryCode = true
        }

        val carrier = card.currentConfig[SimCardInfo.Key.CARRIER_NAME] ?: stored.carrierName
        if (carrier.isBlank()) {
            selectedCarrier = null
            customCarrierName = ""
        } else {
            val matched = PresetCarriers.findByDisplayName(carrier)
            if (matched != null) {
                selectedCarrier = matched
                customCarrierName = matched.displayName
            } else {
                selectedCarrier = PresetCarriers.presets.first { it.isCustom }
                customCarrierName = carrier
            }
        }

        selectedFeatures = card.enabledFeatureIds.ifEmpty { stored.featureIds }
        customEntries = card.customOverrides.ifEmpty { stored.customEntries }
        mergeExisting = stored.mergeExisting
        lastHydratedSubId = card.subId
    }

    suspend fun reload(forceHydrate: Boolean = false) {
        isLoading = true
        val cards = withContext(Dispatchers.IO) { CarrierConfigManager.getSimCards(context) }
        simCards = cards
        val target = cards.find { it.slot == selectedSlot } ?: cards.firstOrNull()
        selectedSlot = target?.slot
        if (target != null && (forceHydrate || lastHydratedSubId != target.subId)) {
            hydrateFormFromCard(target)
        }
        isLoading = false
    }

    // 首次进入及后端切换时重新加载
    LaunchedEffect(activeBackend) {
        lastHydratedSubId = null
        reload(forceHydrate = true)
    }

    // 切回前台自动刷新 SIM 诊断状态（不打断正在编辑的表单）
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && workingAction == WorkingAction.NONE) {
                scope.launch { reload(forceHydrate = false) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun refreshAfterWrite(
        targetSubId: Int,
        rootMode: Boolean,
        predicate: (SimCardInfo) -> Boolean
    ): SimCardInfo? {
        return withContext(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + REFRESH_TIMEOUT_MS
            var latest: List<SimCardInfo> = emptyList()
            var attempts = 0
            while (true) {
                if (rootMode) {
                    if (attempts >= ROOT_REFRESH_MAX_ATTEMPTS) break
                    delay(ROOT_REFRESH_INTERVAL_MS)
                } else {
                    if (System.currentTimeMillis() >= deadline) break
                    delay(REFRESH_INTERVAL_MS)
                }
                attempts++
                latest = CarrierConfigManager.getSimCards(context)
                val card = latest.find { it.subId == targetSubId }
                if (card != null && predicate(card)) {
                    simCards = latest
                    return@withContext card
                }
            }
            if (!rootMode) {
                latest = CarrierConfigManager.getSimCards(context)
            }
            simCards = latest
            latest.find { it.subId == targetSubId }
        }
    }

    val effectiveCountryCode = if (isCustomCountryCode) {
        customCountryCode.trim().uppercase()
    } else {
        selectedCountryCode.trim().uppercase()
    }
    val effectiveCarrierName = if (selectedCarrier?.isCustom == true) {
        customCarrierName.trim()
    } else {
        selectedCarrier?.displayName.orEmpty().trim()
    }
    val isCustomCountryInvalid = isCustomCountryCode &&
        customCountryCode.isNotEmpty() &&
        !CarrierConfigManager.isValidIsoCountryCode(customCountryCode)

    val canSave = selectedSimCard != null &&
        workingAction == WorkingAction.NONE &&
        !isCustomCountryInvalid &&
        (
            CarrierConfigManager.isValidIsoCountryCode(effectiveCountryCode) ||
                effectiveCarrierName.isNotEmpty() ||
                selectedFeatures.isNotEmpty() ||
                customEntries.isNotEmpty()
            )

    fun buildDiagnosticReport(): String {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.3.0"
        val backendLabel = context.getString(
            if (activeBackend == ActiveBackend.ROOT) R.string.backend_root else R.string.backend_shizuku
        )
        return DiagnosticReport.formatReport(
            cards = simCards,
            backendLabel = backendLabel,
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = version
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        // 底部栏自行处理导航栏 inset，避免 Scaffold 默认 inset 与 navigationBarsPadding 重复叠加
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_launcher_foreground),
                            modifier = Modifier.size(36.dp),
                            contentDescription = stringResource(R.string.app_icon_desc),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("Nrfr")
                        AssistChip(
                            onClick = { if (canSwitchBackend) onSwitchBackend() },
                            enabled = canSwitchBackend,
                            label = {
                                Text(
                                    text = stringResource(
                                        if (activeBackend == ActiveBackend.ROOT) {
                                            R.string.backend_root
                                        } else {
                                            R.string.backend_shizuku
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showSettingsDialog = true }) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_title))
                    }
                    IconButton(
                        onClick = { scope.launch { reload(forceHydrate = false) } },
                        enabled = !isLoading && workingAction == WorkingAction.NONE
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.refresh))
                    }
                    IconButton(onClick = onShowAbout) {
                        Icon(Icons.Default.Info, contentDescription = stringResource(R.string.about_title))
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 还原按钮
                    OutlinedButton(
                        onClick = {
                            val simCard = selectedSimCard ?: return@OutlinedButton
                            scope.launch {
                                workingAction = WorkingAction.RESETTING
                                try {
                                    withContext(Dispatchers.IO) {
                                        CarrierConfigManager.resetCarrierConfigWithResult(
                                            context = context,
                                            subId = simCard.subId,
                                            iccid = simCard.iccid,
                                            slot = simCard.slot
                                        )
                                    }
                                    val updated = refreshAfterWrite(
                                        targetSubId = simCard.subId,
                                        rootMode = activeBackend == ActiveBackend.ROOT
                                    ) { it.currentConfig.isEmpty() }
                                    if (updated != null) {
                                        hydrateFormFromCard(updated)
                                    } else {
                                        selectedCountryCode = ""
                                        customCountryCode = ""
                                        isCustomCountryCode = false
                                        selectedCarrier = null
                                        customCarrierName = ""
                                        selectedFeatures = emptySet()
                                        customEntries = emptyList()
                                        mergeExisting = true
                                    }
                                    Toast.makeText(context, R.string.config_reset, Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.reset_failed, e.message ?: ""),
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    workingAction = WorkingAction.NONE
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = selectedSimCard != null && workingAction == WorkingAction.NONE
                    ) {
                        if (workingAction == WorkingAction.RESETTING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(stringResource(R.string.reset_button))
                        }
                    }

                    // 保存按钮
                    Button(
                        onClick = {
                            val simCard = selectedSimCard ?: return@Button
                            scope.launch {
                                workingAction = WorkingAction.SAVING
                                try {
                                    val writeRes = withContext(Dispatchers.IO) {
                                        CarrierConfigManager.applyOverrides(
                                            context = context,
                                            subId = simCard.subId,
                                            countryCode = effectiveCountryCode,
                                            carrierName = effectiveCarrierName,
                                            featureIds = selectedFeatures,
                                            customEntries = customEntries,
                                            mergeExisting = mergeExisting,
                                            iccid = simCard.iccid,
                                            slot = simCard.slot
                                        )
                                    }
                                    val updated = refreshAfterWrite(
                                        targetSubId = simCard.subId,
                                        rootMode = activeBackend == ActiveBackend.ROOT
                                    ) { card ->
                                        val countryOk = effectiveCountryCode.isEmpty() ||
                                            card.currentConfig[SimCardInfo.Key.COUNTRY_CODE]
                                                .equals(effectiveCountryCode, ignoreCase = true) ||
                                            card.simCountryIso.equals(effectiveCountryCode, ignoreCase = true)
                                        val carrierOk = effectiveCarrierName.isEmpty() ||
                                            card.currentConfig[SimCardInfo.Key.CARRIER_NAME] == effectiveCarrierName
                                        countryOk && carrierOk
                                    }
                                    if (updated != null) {
                                        hydrateFormFromCard(updated)
                                    }
                                    val verifiedIso = updated?.simCountryIso
                                        ?.ifBlank { writeRes.verifiedCountryIso }
                                        .orEmpty()
                                    val msg = when {
                                        !writeRes.persistent -> context.getString(R.string.config_saved_temporary)
                                        effectiveCountryCode.isNotEmpty() && verifiedIso.isNotEmpty() ->
                                            context.getString(R.string.config_saved_verified, verifiedIso)
                                        else -> context.getString(R.string.config_saved)
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.save_failed, e.message ?: ""),
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    workingAction = WorkingAction.NONE
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = canSave
                    ) {
                        if (workingAction == WorkingAction.SAVING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text(stringResource(R.string.save_button))
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. SIM 卡选择
            SimCardSelector(
                simCards = simCards,
                selectedSimCard = selectedSimCard,
                isLoading = isLoading,
                isExpanded = isSimCardMenuExpanded,
                onExpandedChange = { isSimCardMenuExpanded = it },
                onSimCardSelected = { card ->
                    selectedSlot = card.slot
                    hydrateFormFromCard(card)
                }
            )

            // 2. 实时状态与诊断卡片
            selectedSimCard?.let { simCard ->
                CurrentConfigDiagnosticCard(
                    simCard = simCard,
                    backendLabel = stringResource(
                        if (activeBackend == ActiveBackend.ROOT) R.string.backend_root else R.string.backend_shizuku
                    ),
                    isRefreshingCarrierConfig = isRefreshingCarrierConfig,
                    onOpenNetworkSettings = {
                        val intents = listOf(
                            Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
                            Intent(Settings.ACTION_WIRELESS_SETTINGS),
                            Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
                        )
                        for (intent in intents) {
                            if (runCatching { context.startActivity(intent) }.isSuccess) break
                        }
                    },
                    onInspectAllConfig = { expertDialogInitialTab = 1 },
                    onRefreshCarrierConfig = {
                        if (!isRefreshingCarrierConfig) {
                            scope.launch {
                                isRefreshingCarrierConfig = true
                                try {
                                    val refreshed = withContext(Dispatchers.IO) {
                                        CarrierConfigManager.refreshCarrierConfig(context, simCard.subId)
                                    }
                                    if (refreshed) {
                                        reload(forceHydrate = false)
                                        Toast.makeText(
                                            context,
                                            R.string.diag_refresh_ok,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.diag_refresh_failed,
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                } catch (e: Exception) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.diag_refresh_failed_detail, e.message ?: ""),
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    isRefreshingCarrierConfig = false
                                }
                            }
                        }
                    },
                    onCopyDiagnosticReport = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText("nrfr_diagnostic_report", buildDiagnosticReport())
                        )
                        Toast.makeText(context, R.string.diag_report_copied, Toast.LENGTH_SHORT).show()
                    },
                    onShareDiagnosticReport = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.diag_report_subject))
                            putExtra(Intent.EXTRA_TEXT, buildDiagnosticReport())
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(share, context.getString(R.string.diag_share_report)))
                        }.onFailure {
                            Toast.makeText(context, R.string.diag_share_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }

            // 3. 场景预设 & 专家模式快捷栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { showProfilesDialog = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.profiles_button), maxLines = 1)
                }
                FilledTonalButton(
                    onClick = { expertDialogInitialTab = 0 },
                    enabled = selectedSimCard != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    val label = if (customEntries.isNotEmpty()) {
                        "${stringResource(R.string.expert_button)} (${customEntries.size})"
                    } else {
                        stringResource(R.string.expert_button)
                    }
                    Text(label, maxLines = 1)
                }
            }

            // 4. 国家码选择（点击打开可搜索弹窗）
            PickerField(
                label = stringResource(R.string.country_code_select_label),
                value = when {
                    isCustomCountryCode -> "${stringResource(R.string.custom)}: ${customCountryCode.ifBlank { "..." }}"
                    selectedCountryCode.isBlank() -> stringResource(R.string.country_not_set)
                    else -> CountryPresets.displayLabel(selectedCountryCode)
                },
                onClick = { showCountryPicker = true }
            )

            if (isCustomCountryCode) {
                CustomCountryCodeInput(
                    value = customCountryCode,
                    isError = isCustomCountryInvalid,
                    onValueChange = { input ->
                        // 严格限制仅允许 ASCII 英文字母，防止 Unicode 字母（如中文）混入
                        val filtered = input.filter { it in 'A'..'Z' || it in 'a'..'z' }.take(2).uppercase()
                        customCountryCode = filtered
                        selectedCountryCode = filtered
                    }
                )
            }

            // 5. 运营商名称选择（点击打开可搜索弹窗，优先置顶所选国家）
            PickerField(
                label = stringResource(R.string.carrier_select_label),
                value = when {
                    selectedCarrier == null -> stringResource(R.string.carrier_not_set)
                    selectedCarrier?.isCustom == true ->
                        "${stringResource(R.string.custom)}: ${customCarrierName.ifBlank { "..." }}"
                    else -> "${selectedCarrier!!.name} (${selectedCarrier!!.displayName})"
                },
                onClick = { showCarrierPicker = true }
            )

            if (selectedCarrier?.isCustom == true) {
                OutlinedTextField(
                    value = customCarrierName,
                    onValueChange = { customCarrierName = it },
                    label = { Text(stringResource(R.string.custom_carrier_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 6. 进阶 CarrierConfig 开关（可折叠卡片）
            AdvancedFeaturesCard(
                expanded = isAdvancedExpanded,
                selectedFeatures = selectedFeatures,
                onToggleExpanded = { isAdvancedExpanded = !isAdvancedExpanded },
                onFeatureToggle = { id, checked ->
                    selectedFeatures = if (checked) selectedFeatures + id else selectedFeatures - id
                }
            )

            // 7. 方案合并模式
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.merge_mode_title),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(
                            if (mergeExisting) R.string.merge_mode_merge_desc else R.string.merge_mode_replace_desc
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = mergeExisting,
                    onCheckedChange = { mergeExisting = it }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    // --- 弹窗区域 ---
    if (showCountryPicker) {
        CountryPickerDialog(
            selectedCode = effectiveCountryCode,
            onDismiss = { showCountryPicker = false },
            onClear = {
                selectedCountryCode = ""
                customCountryCode = ""
                isCustomCountryCode = false
            },
            onSelect = { code ->
                selectedCountryCode = code
                customCountryCode = ""
                isCustomCountryCode = false
            },
            onCustom = {
                isCustomCountryCode = true
                customCountryCode = if (CarrierConfigManager.isValidIsoCountryCode(selectedCountryCode)) {
                    selectedCountryCode
                } else {
                    ""
                }
            }
        )
    }

    if (showCarrierPicker) {
        CarrierPickerDialog(
            selectedCountryCode = effectiveCountryCode,
            selectedCarrier = selectedCarrier,
            onDismiss = { showCarrierPicker = false },
            onClear = {
                selectedCarrier = null
                customCarrierName = ""
            },
            onSelect = { preset ->
                selectedCarrier = preset
                if (!preset.isCustom) {
                    customCarrierName = preset.displayName
                }
            }
        )
    }

    if (showProfilesDialog) {
        ProfilesDialog(
            currentCountryCode = effectiveCountryCode,
            currentCarrierName = effectiveCarrierName,
            currentFeatureIds = selectedFeatures,
            currentCustomEntries = customEntries,
            onDismiss = { showProfilesDialog = false },
            onApplyScenario = { scenario ->
                if (scenario.countryCode.isNotBlank()) {
                    selectedCountryCode = scenario.countryCode
                    isCustomCountryCode = false
                    customCountryCode = ""
                } else {
                    // 场景未指定国家码时明确清空，避免残留上一场景的值
                    selectedCountryCode = ""
                    customCountryCode = ""
                    isCustomCountryCode = false
                }
                if (scenario.carrierName.isNotBlank()) {
                    val matched = PresetCarriers.findByDisplayName(scenario.carrierName)
                    if (matched != null) {
                        selectedCarrier = matched
                        customCarrierName = matched.displayName
                    } else {
                        selectedCarrier = PresetCarriers.presets.first { it.isCustom }
                        customCarrierName = scenario.carrierName
                    }
                } else {
                    selectedCarrier = null
                    customCarrierName = ""
                }
                selectedFeatures = scenario.featureIds
                customEntries = emptyList()
                // 场景预设代表完整意图：保存时完全替换，避免旧场景的国家码/运营商/覆盖项残留
                mergeExisting = false
                if (scenario.featureIds.isNotEmpty()) {
                    isAdvancedExpanded = true
                }
                Toast.makeText(
                    context,
                    context.getString(R.string.profile_applied_toast, context.getString(scenario.titleRes)),
                    Toast.LENGTH_SHORT
                ).show()
            },
            currentMergeExisting = mergeExisting,
            onMergeExistingChange = { mergeExisting = it },
            onApplyProfile = { profile ->
                if (profile.countryCode.isBlank()) {
                    selectedCountryCode = ""
                    customCountryCode = ""
                    isCustomCountryCode = false
                } else if (CountryPresets.findByCode(profile.countryCode) != null) {
                    selectedCountryCode = profile.countryCode
                    customCountryCode = ""
                    isCustomCountryCode = false
                } else {
                    selectedCountryCode = profile.countryCode
                    customCountryCode = profile.countryCode
                    isCustomCountryCode = true
                }

                if (profile.carrierName.isBlank()) {
                    selectedCarrier = null
                    customCarrierName = ""
                } else {
                    val matched = PresetCarriers.findByDisplayName(profile.carrierName)
                    if (matched != null) {
                        selectedCarrier = matched
                        customCarrierName = matched.displayName
                    } else {
                        selectedCarrier = PresetCarriers.presets.first { it.isCustom }
                        customCarrierName = profile.carrierName
                    }
                }
                selectedFeatures = profile.featureIds
                customEntries = profile.customEntries
                mergeExisting = profile.mergeExisting
                if (profile.featureIds.isNotEmpty()) {
                    isAdvancedExpanded = true
                }
                Toast.makeText(
                    context,
                    context.getString(R.string.profile_applied_toast, profile.name),
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    if (showSettingsDialog) {
        AppSettingsDialog(
            onDismiss = { showSettingsDialog = false },
            onSettingsChanged = { ShortcutHelper.refreshDynamicShortcuts(context) }
        )
    }

    val expertTab = expertDialogInitialTab
    if (expertTab != null && selectedSimCard != null) {
        ExpertConfigDialog(
            subId = selectedSimCard.subId,
            initialTab = expertTab,
            customEntries = customEntries,
            onCustomEntriesChange = { customEntries = it },
            onDismiss = { expertDialogInitialTab = null }
        )
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = false,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = null) },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledBorderColor = MaterialTheme.colorScheme.outline,
                disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimCardSelector(
    simCards: List<SimCardInfo>,
    selectedSimCard: SimCardInfo?,
    isLoading: Boolean,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSimCardSelected: (SimCardInfo) -> Unit
) {
    ExposedDropdownMenuBox(
        expanded = isExpanded,
        onExpandedChange = { if (!isLoading && simCards.isNotEmpty()) onExpandedChange(it) }
    ) {
        OutlinedTextField(
            value = selectedSimCard?.let {
                val isoTag = it.simCountryIso.takeIf { iso -> iso.isNotBlank() }?.let { iso -> " · $iso" }.orEmpty()
                "SIM ${it.slot} (${it.displayCarrier}$isoTag)"
            } ?: "",
            onValueChange = {},
            readOnly = true,
            enabled = false,
            label = { Text(stringResource(R.string.sim_card_select_label)) },
            supportingText = if (isLoading || simCards.isEmpty()) {
                {
                    when {
                        isLoading -> Text(stringResource(R.string.loading))
                        simCards.isEmpty() -> Text(stringResource(R.string.no_sim_detected))
                    }
                }
            } else {
                null
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isExpanded) },
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = MaterialTheme.colorScheme.onSurface,
                disabledBorderColor = if (isExpanded) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                disabledLabelColor = if (isExpanded) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .clickable(enabled = !isLoading && simCards.isNotEmpty()) {
                    onExpandedChange(!isExpanded)
                }
        )
        ExposedDropdownMenu(
            expanded = isExpanded,
            onDismissRequest = { onExpandedChange(false) }
        ) {
            simCards.forEach { simCard ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("SIM ${simCard.slot} (${simCard.displayCarrier}) · Sub ${simCard.subId}")
                            when {
                                simCard.hasError -> Text(
                                    text = simCard.errorMessage ?: stringResource(R.string.config_read_error),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                simCard.currentConfig.isEmpty() -> Text(
                                    text = "${stringResource(R.string.no_override_config)} · ISO: ${simCard.simCountryIso.ifBlank { "-" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                else -> {
                                    val summary = simCard.currentConfig.entries.map { (k, v) ->
                                        configEntryLabel(k, v)
                                    }.joinToString(" · ")
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    },
                    onClick = {
                        onSimCardSelected(simCard)
                        onExpandedChange(false)
                    }
                )
            }
        }
    }
}

@Composable
private fun CurrentConfigDiagnosticCard(
    simCard: SimCardInfo,
    backendLabel: String,
    isRefreshingCarrierConfig: Boolean,
    onOpenNetworkSettings: () -> Unit,
    onInspectAllConfig: () -> Unit,
    onRefreshCarrierConfig: () -> Unit,
    onCopyDiagnosticReport: () -> Unit,
    onShareDiagnosticReport: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.current_config_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (simCard.simCountryIso.isNotBlank()) {
                    val overrideCountry = simCard.currentConfig[SimCardInfo.Key.COUNTRY_CODE]
                    val verified = !overrideCountry.isNullOrBlank() &&
                        overrideCountry.equals(simCard.simCountryIso, ignoreCase = true)
                    SuggestionChip(
                        onClick = {},
                        label = {
                            Text(
                                text = "${CountryPresets.countryCodeToFlag(simCard.simCountryIso)} ${simCard.simCountryIso}" +
                                    if (verified) " ✓" else "",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    )
                }
            }

            // 真实诊断行
            DiagnosticRow(
                label = stringResource(R.string.diag_effective_iso),
                value = simCard.simCountryIso.ifBlank { "-" }
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_network_iso),
                value = simCard.networkCountryIso.ifBlank { "-" }
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_spn),
                value = simCard.spn.ifBlank { "-" }
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_gid1),
                value = simCard.gid1.ifBlank { "-" }
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_voice_roaming),
                value = stringResource(if (simCard.voiceRoaming) R.string.yes else R.string.no)
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_data_roaming),
                value = stringResource(if (simCard.dataRoaming) R.string.yes else R.string.no)
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_network_type),
                value = DiagnosticReport.networkTypeLabel(simCard.networkType)
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_backend),
                value = backendLabel
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_android_version),
                value = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            )
            DiagnosticRow(
                label = stringResource(R.string.diag_iccid_masked),
                value = DiagnosticReport.maskIccid(simCard.iccid)
            )
            if (simCard.simOperator.isNotBlank()) {
                DiagnosticRow(
                    label = stringResource(R.string.diag_mcc_mnc),
                    value = "${simCard.simOperator} (${simCard.simOperatorName.ifBlank { "-" }})"
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

            when {
                simCard.hasError -> Text(
                    text = simCard.errorMessage?.let {
                        "${stringResource(R.string.config_read_error)} ($it)"
                    } ?: stringResource(R.string.config_read_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                simCard.currentConfig.isEmpty() -> Text(
                    text = stringResource(R.string.no_override_config),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> {
                    simCard.currentConfig.forEach { (key, value) ->
                        Text(
                            text = configEntryLabel(key, value),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    when (simCard.persistenceMode) {
                        PersistenceMode.PERSISTENT -> Text(
                            text = stringResource(R.string.diag_persistence_persistent),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        PersistenceMode.TEMPORARY -> Text(
                            text = stringResource(R.string.diag_persistence_temporary),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        PersistenceMode.UNKNOWN -> Unit
                    }
                }
            }

            // 快捷诊断操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onOpenNetworkSettings,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_open_network_settings))
                }
                TextButton(
                    onClick = onInspectAllConfig,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_inspect_all_config))
                }
            }
            OutlinedButton(
                onClick = onRefreshCarrierConfig,
                enabled = !isRefreshingCarrierConfig,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (isRefreshingCarrierConfig) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.diag_refreshing))
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_refresh_carrier_config))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onCopyDiagnosticReport,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_copy_report), maxLines = 1)
                }
                TextButton(
                    onClick = onShareDiagnosticReport,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.diag_share_report), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun configEntryLabel(key: String, value: String): String {
    val label = when (key) {
        SimCardInfo.Key.COUNTRY_CODE -> stringResource(R.string.entry_country_code)
        SimCardInfo.Key.CARRIER_NAME -> stringResource(R.string.entry_carrier_name)
        SimCardInfo.Key.FEATURES -> stringResource(R.string.entry_features)
        SimCardInfo.Key.CUSTOM_COUNT -> stringResource(R.string.entry_custom_count)
        else -> key
    }
    val displayValue = if (key == SimCardInfo.Key.FEATURES) {
        val separator = stringResource(R.string.list_separator)
        value.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { id ->
                val resId = CarrierFeatureFlags.byId[id]?.titleRes
                if (resId != null) stringResource(resId) else id
            }
            .joinToString(separator)
    } else {
        value
    }
    return "$label: $displayValue"
}

@Composable
private fun CustomCountryCodeInput(
    value: String,
    isError: Boolean,
    onValueChange: (String) -> Unit
) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        isError = isError,
        label = { Text(stringResource(R.string.custom_country_code_label)) },
        supportingText = if (isError) {
            { Text(stringResource(R.string.custom_country_code_error)) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AdvancedFeaturesCard(
    expanded: Boolean,
    selectedFeatures: Set<String>,
    onToggleExpanded: () -> Unit,
    onFeatureToggle: (String, Boolean) -> Unit
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val countSuffix = if (selectedFeatures.isNotEmpty()) " (${selectedFeatures.size})" else ""
                    Text(
                        text = stringResource(R.string.advanced_features_title) + countSuffix,
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = stringResource(R.string.advanced_features_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.padding(bottom = 4.dp))
                    CarrierFeatureFlags.all.forEach { flag ->
                        val checked = flag.id in selectedFeatures
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFeatureToggle(flag.id, !checked) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(flag.titleRes),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = stringResource(flag.descRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = checked,
                                onCheckedChange = { onFeatureToggle(flag.id, it) }
                            )
                        }
                    }
                }
            }
        }
    }
}
