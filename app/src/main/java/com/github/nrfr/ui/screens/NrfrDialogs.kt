package com.github.nrfr.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.data.CarrierFeatureFlags
import com.github.nrfr.data.CountryPresets
import com.github.nrfr.data.PresetCarriers
import com.github.nrfr.data.ProfileStore
import com.github.nrfr.data.SnapshotStore
import com.github.nrfr.manager.CarrierConfigDiff
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.model.CarrierProfile
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CountryPickerDialog(
    selectedCode: String,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onSelect: (String) -> Unit,
    onCustom: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        CountryPresets.countries.filter { it.matches(query) }
    }
    val popular = remember(filtered) { filtered.filter { it.popular } }
    val others = remember(filtered) { filtered.filter { !it.popular } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.country_picker_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.clear))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    if (query.isBlank()) {
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.country_not_set)) },
                                modifier = Modifier.clickable {
                                    onClear()
                                    onDismiss()
                                }
                            )
                        }
                        item {
                            ListItem(
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.custom),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                modifier = Modifier.clickable {
                                    onCustom()
                                    onDismiss()
                                }
                            )
                        }
                        item { HorizontalDivider() }
                    }
                    if (popular.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.country_section_popular),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp)
                            )
                        }
                        items(popular, key = { it.code }) { country ->
                            val selected = country.code.equals(selectedCode, ignoreCase = true)
                            ListItem(
                                headlineContent = {
                                    Text("${country.flag} ${country.localizedName()} (${country.code})")
                                },
                                colors = ListItemDefaults.colors(
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                ),
                                modifier = Modifier.clickable {
                                    onSelect(country.code)
                                    onDismiss()
                                }
                            )
                        }
                    }
                    if (others.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.country_section_other),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp)
                            )
                        }
                        items(others, key = { it.code }) { country ->
                            val selected = country.code.equals(selectedCode, ignoreCase = true)
                            ListItem(
                                headlineContent = {
                                    Text("${country.flag} ${country.localizedName()} (${country.code})")
                                },
                                colors = ListItemDefaults.colors(
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                ),
                                modifier = Modifier.clickable {
                                    onSelect(country.code)
                                    onDismiss()
                                }
                            )
                        }
                    }
                    if (popular.isEmpty() && others.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.no_search_results),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )

}

@Composable
fun CarrierPickerDialog(
    selectedCountryCode: String,
    selectedCarrier: PresetCarriers.CarrierPreset?,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onSelect: (PresetCarriers.CarrierPreset) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val allNonCustom = remember { PresetCarriers.presets.filter { !it.isCustom } }
    val customOption = remember { PresetCarriers.presets.first { it.isCustom } }

    val filtered = remember(query) { allNonCustom.filter { it.matches(query) } }
    val matched = remember(filtered, selectedCountryCode) {
        if (selectedCountryCode.length == 2) {
            filtered.filter { it.region.equals(selectedCountryCode, ignoreCase = true) }
        } else {
            emptyList()
        }
    }
    val remaining = remember(filtered, matched) {
        val matchedSet = matched.toSet()
        filtered.filterNot { it in matchedSet }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.carrier_picker_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.clear))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    if (query.isBlank()) {
                        item {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.carrier_not_set)) },
                                modifier = Modifier.clickable {
                                    onClear()
                                    onDismiss()
                                }
                            )
                        }
                        item {
                            ListItem(
                                headlineContent = {
                                    Text(
                                        stringResource(R.string.custom),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                },
                                modifier = Modifier.clickable {
                                    onSelect(customOption)
                                    onDismiss()
                                }
                            )
                        }
                        item { HorizontalDivider() }
                    }

                    if (matched.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.carrier_section_matched),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp)
                            )
                        }
                        items(matched, key = { "m_${it.region}_${it.displayName}" }) { carrier ->
                            CarrierItemRow(
                                carrier = carrier,
                                isSelected = selectedCarrier?.displayName == carrier.displayName &&
                                    selectedCarrier.region == carrier.region,
                                onClick = {
                                    onSelect(carrier)
                                    onDismiss()
                                }
                            )
                        }
                        item { HorizontalDivider() }
                    }

                    if (remaining.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.carrier_section_all),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp)
                            )
                        }
                        items(remaining, key = { "r_${it.region}_${it.displayName}" }) { carrier ->
                            CarrierItemRow(
                                carrier = carrier,
                                isSelected = selectedCarrier?.displayName == carrier.displayName &&
                                    selectedCarrier.region == carrier.region,
                                onClick = {
                                    onSelect(carrier)
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (matched.isEmpty() && remaining.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.no_search_results),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )

}

@Composable
private fun CarrierItemRow(
    carrier: PresetCarriers.CarrierPreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(carrier.name) },
        supportingContent = {
            Text("${CountryPresets.displayLabel(carrier.region)} · ${carrier.displayName}")
        },
        colors = ListItemDefaults.colors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
fun ProfilesDialog(
    currentCountryCode: String,
    currentCarrierName: String,
    currentFeatureIds: Set<String>,
    currentCustomEntries: List<ConfigEntry>,
    currentMergeExisting: Boolean,
    onDismiss: () -> Unit,
    onMergeExistingChange: (Boolean) -> Unit,
    onApplyScenario: (CarrierFeatureFlags.ScenarioPreset) -> Unit,
    onApplyProfile: (CarrierProfile) -> Unit
) {
    val context = LocalContext.current
    var tabIndex by remember { mutableIntStateOf(0) }
    var profiles by remember { mutableStateOf(ProfileStore.loadAll(context)) }
    var tileProfileId by remember { mutableStateOf(ProfileStore.getTileProfileId(context)) }
    var newProfileName by remember { mutableStateOf("") }
    var showImportBox by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profiles_dialog_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                PrimaryTabRow(selectedTabIndex = tabIndex) {
                    Tab(
                        selected = tabIndex == 0,
                        onClick = { tabIndex = 0 },
                        text = { Text(stringResource(R.string.profiles_tab_scenarios)) }
                    )
                    Tab(
                        selected = tabIndex == 1,
                        onClick = { tabIndex = 1 },
                        text = { Text(stringResource(R.string.profiles_tab_saved)) }
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))

                if (tabIndex == 0) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(CarrierFeatureFlags.scenarios, key = { it.id }) { scenario ->
                            OutlinedCard(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    onApplyScenario(scenario)
                                    onDismiss()
                                }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(scenario.titleRes),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = stringResource(scenario.descRes),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        onApplyScenario(scenario)
                                        onDismiss()
                                    }) {
                                        Text(stringResource(R.string.profile_apply))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 保存当前表单为新方案
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.profile_save_merge_mode),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = stringResource(
                                        if (currentMergeExisting) R.string.merge_mode_merge_desc
                                        else R.string.merge_mode_replace_desc
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = currentMergeExisting,
                                onCheckedChange = onMergeExistingChange
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newProfileName,
                                onValueChange = { newProfileName = it },
                                placeholder = { Text(stringResource(R.string.profile_name_hint)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalIconButton(
                                onClick = {
                                    val trimmed = newProfileName.trim()
                                    if (trimmed.isEmpty()) return@FilledTonalIconButton
                                    val created = CarrierProfile(
                                        id = CarrierProfile.newId(),
                                        name = trimmed,
                                        countryCode = currentCountryCode.uppercase(),
                                        carrierName = currentCarrierName,
                                        featureIds = currentFeatureIds,
                                        customEntries = currentCustomEntries,
                                        mergeExisting = currentMergeExisting
                                    )
                                    profiles = ProfileStore.upsert(context, created)
                                    newProfileName = ""
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.profile_saved_toast, trimmed),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                enabled = newProfileName.isNotBlank()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.profile_save_current))
                            }
                        }

                        // 导出 / 导入按钮
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val json = ProfileStore.exportToJson(profiles)
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("nrfr_profiles", json))
                                    Toast.makeText(context, R.string.profile_export_copied, Toast.LENGTH_SHORT).show()
                                },
                                enabled = profiles.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.profile_export_json))
                            }
                            OutlinedButton(
                                onClick = { showImportBox = !showImportBox },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.profile_import_json))
                            }
                        }

                        if (showImportBox) {
                            OutlinedTextField(
                                value = importJsonText,
                                onValueChange = { importJsonText = it },
                                label = { Text(stringResource(R.string.profile_import_hint)) },
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    runCatching {
                                        ProfileStore.importFromJson(context, importJsonText)
                                    }.onSuccess { (count, updated) ->
                                        profiles = updated
                                        importJsonText = ""
                                        showImportBox = false
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.profile_import_success, count),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.profile_import_failed, err.message ?: ""),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                enabled = importJsonText.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.confirm))
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (profiles.isEmpty()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.profile_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                items(profiles, key = { it.id }) { profile ->
                                    val isTileDefault = profile.id == tileProfileId
                                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = profile.name,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = {
                                                        val nextId = if (isTileDefault) null else profile.id
                                                        ProfileStore.setTileProfileId(context, nextId)
                                                        tileProfileId = nextId
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.Default.Star,
                                                        contentDescription = stringResource(R.string.profile_set_tile),
                                                        tint = if (isTileDefault) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            MaterialTheme.colorScheme.outline
                                                        }
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        profiles = ProfileStore.delete(context, profile.id)
                                                        tileProfileId = ProfileStore.getTileProfileId(context)
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.Default.Delete,
                                                        contentDescription = stringResource(R.string.delete)
                                                    )
                                                }
                                            }
                                            val summary = buildList {
                                                if (profile.countryCode.isNotBlank()) add(profile.countryCode)
                                                if (profile.carrierName.isNotBlank()) add(profile.carrierName)
                                                if (profile.featureIds.isNotEmpty()) {
                                                    add(
                                                        context.getString(
                                                            R.string.profile_summary_flags,
                                                            profile.featureIds.size
                                                        )
                                                    )
                                                }
                                                if (profile.customEntries.isNotEmpty()) {
                                                    add(
                                                        context.getString(
                                                            R.string.profile_summary_custom,
                                                            profile.customEntries.size
                                                        )
                                                    )
                                                }
                                                add(
                                                    context.getString(
                                                        if (profile.mergeExisting) R.string.profile_merge_merge_short
                                                        else R.string.profile_merge_replace_short
                                                    )
                                                )
                                                if (isTileDefault) add(stringResource(R.string.profile_is_tile))
                                            }.joinToString(" · ")
                                            if (summary.isNotBlank()) {
                                                Text(
                                                    text = summary,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            TextButton(
                                                onClick = {
                                                    onApplyProfile(profile)
                                                    onDismiss()
                                                },
                                                modifier = Modifier.align(Alignment.End)
                                            ) {
                                                Text(stringResource(R.string.profile_apply))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@Composable
fun AppSettingsDialog(
    onDismiss: () -> Unit,
    onSettingsChanged: () -> Unit
) {
    val context = LocalContext.current
    var autoReplay by remember { mutableStateOf(AppSettings.isAutoReplayEnabled(context)) }
    var automationEnabled by remember { mutableStateOf(AppSettings.isAutomationEnabled(context)) }
    var automationToken by remember { mutableStateOf(AppSettings.getAutomationToken(context)) }
    var tileTarget by remember { mutableStateOf(AppSettings.getTileTarget(context)) }
    var tileMode by remember { mutableStateOf(AppSettings.getTileMode(context)) }
    val lastAutomationResult = remember { AppSettings.getLastAutomationResult(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_auto_replay_title),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_auto_replay_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoReplay,
                        onCheckedChange = {
                            autoReplay = it
                            AppSettings.setAutoReplayEnabled(context, it)
                            onSettingsChanged()
                        }
                    )
                }

                HorizontalDivider()

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_automation_title),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_automation_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = automationEnabled,
                        onCheckedChange = {
                            automationEnabled = it
                            AppSettings.setAutomationEnabled(context, it)
                            onSettingsChanged()
                        }
                    )
                }
                OutlinedTextField(
                    value = automationToken,
                    onValueChange = {
                        automationToken = it
                        AppSettings.setAutomationToken(context, it)
                    },
                    enabled = automationEnabled,
                    label = { Text(stringResource(R.string.settings_token_label)) },
                    supportingText = { Text(stringResource(R.string.settings_token_helper)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (lastAutomationResult.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.settings_last_automation),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = lastAutomationResult,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.settings_tile_title),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        AppSettings.TILE_TARGET_SIM1 to R.string.settings_tile_target_sim1,
                        AppSettings.TILE_TARGET_SIM2 to R.string.settings_tile_target_sim2,
                        AppSettings.TILE_TARGET_ALL to R.string.settings_tile_target_all
                    ).forEach { (value, labelRes) ->
                        FilterChip(
                            selected = tileTarget == value,
                            onClick = {
                                tileTarget = value
                                AppSettings.setTileTarget(context, value)
                                onSettingsChanged()
                            },
                            label = { Text(stringResource(labelRes), maxLines = 1) }
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_tile_mode_title),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = tileMode == AppSettings.TILE_MODE_CYCLE,
                        onClick = {
                            tileMode = AppSettings.TILE_MODE_CYCLE
                            AppSettings.setTileMode(context, tileMode)
                            onSettingsChanged()
                        },
                        label = { Text(stringResource(R.string.settings_tile_mode_cycle), maxLines = 1) }
                    )
                    FilterChip(
                        selected = tileMode == AppSettings.TILE_MODE_TOGGLE,
                        onClick = {
                            tileMode = AppSettings.TILE_MODE_TOGGLE
                            AppSettings.setTileMode(context, tileMode)
                            onSettingsChanged()
                        },
                        label = { Text(stringResource(R.string.settings_tile_mode_toggle), maxLines = 1) }
                    )
                }
                Text(
                    text = stringResource(
                        if (tileMode == AppSettings.TILE_MODE_CYCLE) R.string.settings_tile_mode_cycle_desc
                        else R.string.settings_tile_mode_toggle_desc
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpertConfigDialog(
    subId: Int,
    initialTab: Int = 0,
    customEntries: List<ConfigEntry>,
    onCustomEntriesChange: (List<ConfigEntry>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var tabIndex by remember { mutableIntStateOf(initialTab) }
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }
    var newType by remember { mutableStateOf(ConfigValueType.BOOLEAN) }

    var systemEntries by remember { mutableStateOf<List<ConfigEntry>>(emptyList()) }
    var systemLoading by remember { mutableStateOf(false) }
    var systemError by remember { mutableStateOf<String?>(null) }
    var systemSearch by remember { mutableStateOf("") }
    var snapshotBaseline by remember { mutableStateOf(SnapshotStore.load(context, subId)) }
    var diffOnly by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<List<ConfigEntry>?>(null) }
    var snapshotMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tabIndex, subId) {
        if (tabIndex == 1 && systemEntries.isEmpty() && !systemLoading) {
            systemLoading = true
            systemError = null
            runCatching {
                withContext(Dispatchers.IO) {
                    CarrierConfigManager.getAllCarrierConfig(context, subId)
                }
            }.onSuccess {
                systemEntries = it
            }.onFailure {
                systemError = it.message ?: it.javaClass.simpleName
            }
            systemLoading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.expert_dialog_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                PrimaryTabRow(selectedTabIndex = tabIndex) {
                    Tab(
                        selected = tabIndex == 0,
                        onClick = { tabIndex = 0 },
                        text = { Text(stringResource(R.string.expert_tab_custom, customEntries.size)) }
                    )
                    Tab(
                        selected = tabIndex == 1,
                        onClick = { tabIndex = 1 },
                        text = { Text(stringResource(R.string.expert_tab_system)) }
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))

                if (tabIndex == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newKey,
                            onValueChange = { newKey = it },
                            label = { Text(stringResource(R.string.expert_key_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                ConfigValueType.BOOLEAN to "Bool",
                                ConfigValueType.STRING to "Str",
                                ConfigValueType.INT to "Int",
                                ConfigValueType.INT_ARRAY to "Int[]",
                                ConfigValueType.STRING_ARRAY to "Str[]"
                            ).forEach { (type, label) ->
                                FilterChip(
                                    selected = newType == type,
                                    onClick = {
                                        newType = type
                                        if (type == ConfigValueType.BOOLEAN && newValue.isBlank()) {
                                            newValue = "true"
                                        }
                                    },
                                    label = { Text(label, maxLines = 1) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = newValue,
                            onValueChange = { newValue = it },
                            label = { Text(stringResource(R.string.expert_value_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val k = newKey.trim()
                                if (k.isEmpty()) return@Button
                                val updated = customEntries.filterNot { it.key == k } +
                                    ConfigEntry(k, newType, newValue.trim())
                                onCustomEntriesChange(updated)
                                newKey = ""
                                newValue = ""
                            },
                            enabled = newKey.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.expert_add_entry))
                        }

                        HorizontalDivider()

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                        ) {
                            if (customEntries.isEmpty()) {
                                item {
                                    Text(
                                        text = stringResource(R.string.expert_no_custom),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            } else {
                                items(customEntries, key = { it.key }) { entry ->
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                entry.key,
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        },
                                        supportingContent = {
                                            Text("${entry.type.name}: ${entry.value}")
                                        },
                                        trailingContent = {
                                            IconButton(onClick = {
                                                onCustomEntriesChange(customEntries.filterNot { it.key == entry.key })
                                            }) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = stringResource(R.string.delete)
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = systemSearch,
                            onValueChange = { systemSearch = it },
                            placeholder = { Text(stringResource(R.string.search_hint)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = !diffOnly,
                                onClick = { diffOnly = false },
                                label = { Text(stringResource(R.string.expert_filter_all), maxLines = 1) }
                            )
                            FilterChip(
                                selected = diffOnly,
                                enabled = snapshotBaseline != null,
                                onClick = { diffOnly = true },
                                label = { Text(stringResource(R.string.expert_filter_diff_only), maxLines = 1) }
                            )
                            Text(
                                text = stringResource(
                                    if (snapshotBaseline != null) R.string.expert_snapshot_available
                                    else R.string.expert_snapshot_missing
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (systemEntries.isNotEmpty()) {
                                        SnapshotStore.save(context, subId, systemEntries)
                                        snapshotBaseline = systemEntries
                                        snapshotMessage = context.getString(R.string.expert_snapshot_saved)
                                        Toast.makeText(
                                            context,
                                            R.string.expert_snapshot_saved,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                enabled = systemEntries.isNotEmpty() && !systemLoading,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Text(stringResource(R.string.expert_snapshot_save), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val base = snapshotBaseline ?: systemEntries
                                    if (base.isNotEmpty()) {
                                        val json = SnapshotStore.exportJson(base)
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("nrfr_carrier_snapshot", json))
                                        snapshotMessage = context.getString(
                                            R.string.expert_snapshot_exported,
                                            base.size
                                        )
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.expert_snapshot_exported, base.size),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                                enabled = (snapshotBaseline ?: systemEntries).isNotEmpty() && !systemLoading,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Text(stringResource(R.string.expert_snapshot_export), maxLines = 1)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val raw = cm.primaryClip
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)
                                        ?.coerceToText(context)
                                        ?.toString()
                                        .orEmpty()
                                    runCatching { SnapshotStore.parseSnapshot(raw) }
                                        .onSuccess { imported ->
                                            SnapshotStore.save(context, subId, imported)
                                            snapshotBaseline = imported
                                            snapshotMessage = context.getString(
                                                R.string.expert_snapshot_imported,
                                                imported.size
                                            )
                                            Toast.makeText(
                                                context,
                                                context.getString(
                                                    R.string.expert_snapshot_imported,
                                                    imported.size
                                                ),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                context.getString(
                                                    R.string.expert_snapshot_import_failed,
                                                    err.message ?: ""
                                                ),
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                },
                                enabled = !systemLoading,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Text(stringResource(R.string.expert_snapshot_import), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val snapshot = snapshotBaseline ?: SnapshotStore.load(context, subId)
                                    if (snapshot == null) {
                                        Toast.makeText(
                                            context,
                                            R.string.expert_snapshot_none,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        pendingRestore = snapshot
                                    }
                                },
                                enabled = !restoring && !systemLoading,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    stringResource(
                                        if (restoring) R.string.expert_snapshot_restoring
                                        else R.string.expert_snapshot_restore
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                        snapshotMessage?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        when {
                            systemLoading -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                            systemError != null -> Text(
                                text = systemError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                            else -> {
                                val diffMap = remember(systemEntries, snapshotBaseline) {
                                    snapshotBaseline?.let { baseline ->
                                        CarrierConfigDiff.diff(baseline, systemEntries).associateBy { it.key }
                                    } ?: emptyMap()
                                }
                                val diffActive = diffOnly && snapshotBaseline != null
                                val filtered = remember(systemEntries, systemSearch, diffMap, diffActive) {
                                    val q = systemSearch.trim()
                                    systemEntries.filter { entry ->
                                        (!diffActive || diffMap.containsKey(entry.key)) &&
                                            (q.isEmpty() ||
                                                entry.key.contains(q, ignoreCase = true) ||
                                                entry.value.contains(q, ignoreCase = true))
                                    }
                                }
                                Text(
                                    text = if (diffActive) {
                                        stringResource(R.string.expert_diff_entries, filtered.size)
                                    } else {
                                        stringResource(R.string.expert_total_entries, filtered.size)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (diffActive && filtered.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.expert_no_diff),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp)
                                ) {
                                    items(filtered, key = { it.key }) { item ->
                                        ListItem(
                                            headlineContent = {
                                                Text(
                                                    text = item.key,
                                                    fontFamily = FontFamily.Monospace,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            supportingContent = {
                                                Text(
                                                    text = "[${item.type.name}] ${item.value}",
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            trailingContent = {
                                                TextButton(onClick = {
                                                    newKey = item.key
                                                    newType = item.type
                                                    newValue = item.value
                                                    tabIndex = 0
                                                }) {
                                                    Text(stringResource(R.string.expert_copy_to_custom))
                                                }
                                            }
                                        )
                                        HorizontalDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )

    pendingRestore?.let { snapshot ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(stringResource(R.string.expert_restore_title)) },
            text = {
                Text(
                    text = stringResource(R.string.expert_restore_warning, snapshot.size),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRestore = null
                        scope.launch {
                            restoring = true
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    CarrierConfigManager.applyOverrides(
                                        context = context,
                                        subId = subId,
                                        countryCode = "",
                                        carrierName = "",
                                        featureIds = emptySet(),
                                        customEntries = snapshot,
                                        mergeExisting = false
                                    )
                                }
                            }.onSuccess {
                                onCustomEntriesChange(snapshot)
                                systemEntries = snapshot
                                snapshotBaseline = snapshot
                                snapshotMessage = context.getString(
                                    R.string.expert_restore_success,
                                    snapshot.size
                                )
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.expert_restore_success, snapshot.size),
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.expert_restore_failed,
                                        err.message ?: ""
                                    ),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            restoring = false
                        }
                    }
                ) {
                    Text(stringResource(R.string.expert_restore_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}
