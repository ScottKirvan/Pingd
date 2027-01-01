package com.bojustudio.pingd.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.bojustudio.pingd.app.BuildConfig
import com.bojustudio.pingd.app.permissions.LocationPermissionStatus
import com.bojustudio.pingd.app.prefs.NetworkScope
import com.bojustudio.pingd.app.prefs.PingdPreferences
import com.bojustudio.pingd.app.prefs.PingdPreferencesRepository
import com.bojustudio.pingd.app.prefs.isValidHostname
import com.bojustudio.pingd.app.service.PingdStatusService
import com.bojustudio.pingd.app.state.PingdActivityStatus
import com.bojustudio.pingd.app.state.describe
import com.bojustudio.pingd.app.state.PingdRuntimeStatus
import com.bojustudio.pingd.core.probe.ProbeTarget
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// Compose test tags: stable identifiers for UI tests, since some of the controls below
// (Switch, dropdown entries) aren't reliably targetable by visible text alone once there's
// more than one on screen with similar labels.
const val TAG_MASTER_TOGGLE = "settings_master_toggle"
const val TAG_HIDE_WHEN_DISABLED_TOGGLE = "settings_hide_when_disabled_toggle"
const val TAG_NETWORK_SCOPE_DROPDOWN = "settings_network_scope_dropdown"
const val TAG_SCOPE_WIFI_ONLY = "settings_scope_wifi_only"
const val TAG_SCOPE_ANY_CONNECTION = "settings_scope_any_connection"
const val TAG_SCOPE_CELLULAR_ONLY = "settings_scope_cellular_only"
const val TAG_SCOPE_SSID_WHITELIST = "settings_scope_ssid_whitelist"
const val TAG_SSID_INPUT = "settings_ssid_input"
const val TAG_SSID_ADD_BUTTON = "settings_ssid_add_button"
const val TAG_PING_TARGET_DROPDOWN = "settings_ping_target_dropdown"
const val TAG_PING_TARGET_DEFAULT = "settings_ping_target_default"
const val TAG_PING_TARGET_ALTERNATE = "settings_ping_target_alternate"
const val TAG_PING_TARGET_CUSTOM_OPTION = "settings_ping_target_custom_option"
const val TAG_PING_TARGET_CUSTOM_INPUT = "settings_ping_target_custom_input"
const val TAG_PING_TARGET_CUSTOM_SAVE = "settings_ping_target_custom_save"
const val TAG_STEP_DELAY_SLIDER = "settings_step_delay_slider"
const val TAG_HISTORY_WINDOW_SLIDER = "settings_history_window_slider"
const val TAG_STATUS_LINE = "settings_status_line"

/** Test tag for a whitelist entry's remove button; one per SSID, so it's parameterized. */
fun ssidRemoveButtonTag(ssid: String) = "settings_ssid_remove_$ssid"

/** Visual weight for a disabled control group -- Material's own convention for "present but
 * not interactive," not an arbitrary number. */
private const val DISABLED_ALPHA = 0.38f

/** Whole minutes of [PingdPreferences.historyWindowMs], for the slider that edits it. */
private fun historyWindowMinutes(windowMs: Long): Int =
    (windowMs / PingdPreferences.HISTORY_WINDOW_STEP_MS).toInt()

private val HISTORY_WINDOW_MINUTES_RANGE: ClosedFloatingPointRange<Float> =
    historyWindowMinutes(PingdPreferences.HISTORY_WINDOW_RANGE_MS.first).toFloat()..
        historyWindowMinutes(PingdPreferences.HISTORY_WINDOW_RANGE_MS.last).toFloat()

/** `Slider.steps` counts the stops *between* the endpoints, so a 1..30-minute slider that
 * lands on whole minutes has 28 of them. */
private val HISTORY_WINDOW_SLIDER_STEPS: Int =
    (HISTORY_WINDOW_MINUTES_RANGE.endInclusive - HISTORY_WINDOW_MINUTES_RANGE.start).toInt() - 1

/**
 * Stage 3's real settings screen — replaces Stage 0's throwaway `PlaceholderScreen`. Covers
 * every preference in the spec's "User Preferences" section: master enable/disable, hide
 * when disabled, network scope (including SSID whitelist management), and ping target host
 * (defaults + custom override).
 *
 * Deliberately does not read or display "is the current network in scope right now" —
 * that's Stage 4's live `ConnectivityManager` job (see
 * [com.bojustudio.pingd.app.state.NetworkScopeStatus]); this screen only edits the *settings*
 * that decide what counts as in scope, not the live signal itself.
 *
 * Talks directly to [PingdPreferencesRepository] rather than through a `ViewModel` — the
 * repository's `Flow` is already the single source of truth
 * [com.bojustudio.pingd.app.service.PingdStatusService] reads from, and this screen has no
 * other state to own (no loading/error states beyond "not yet loaded", handled by
 * [PingdPreferences]'s own defaults as the `collectAsState` seed). Introducing a
 * `ViewModel` layer with nothing of its own to coordinate would be structure for its own
 * sake.
 *
 * Everything below the master toggle is visually dimmed and non-interactive while the master
 * toggle itself is off — with the whole feature disabled, there's nothing for those settings
 * to affect right now, and graying them out makes that legible at a glance instead of leaving
 * a settings screen that looks fully live while doing nothing.
 */
@Composable
fun SettingsScreen(
    repository: PingdPreferencesRepository,
    modifier: Modifier = Modifier,
) {
    val preferences by repository.preferencesFlow.collectAsState(initial = PingdPreferences())
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current

    // The service applying a settings change (writing the DataStore value, that reaching its
    // collector, and it actually calling startForeground()/stopSelf()) is three separate
    // asynchronous steps, not one atomic operation -- there's a real, measurable window where
    // "what's requested" and "what's actually running" disagree. `isPending` locks every
    // control on this screen for exactly that window, using [PingdRuntimeStatus]'s sequence
    // number (not the visibility value alone, which can't distinguish "nothing happened yet"
    // from "the service re-confirmed the same state it was already in") to know when the
    // service has genuinely caught up, rather than guessing at a delay.
    val activityStatus by PingdActivityStatus.activity.collectAsState()
    val runtimeReport by PingdRuntimeStatus.reports.collectAsState()
    var pendingBaselineSequence by remember { mutableStateOf<Int?>(null) }
    val isPending = pendingBaselineSequence?.let { runtimeReport.sequence <= it } ?: false

    /**
     * The single path every preference edit on this screen goes through: lock the panel
     * immediately, persist the new value, and only *then* nudge the service.
     *
     * The ordering is the point. [ensureServiceRunning] used to run synchronously, before the
     * coroutine that persists the value had even been launched. For a control edited while the
     * service is already running that's harmless -- the running instance's collector sees the
     * write whenever it lands. But the master toggle is actionable while the service is *not*
     * running at all (turning it off drives HIDDEN, which calls `stopSelf()`), and turning it
     * back on is exactly the case where [ensureServiceRunning] has to start a brand-new
     * instance whose first `preferencesFlow` read takes whatever is on disk at that moment.
     * A Binder round-trip and a coroutine-dispatched DataStore write have no ordering
     * guarantee relative to each other, so that read could still see the stale "off" -- the
     * new instance would derive HIDDEN, call `stopSelf()` again, tear down the collector it
     * had just subscribed, and the real write would land moments later with nothing listening.
     * The icon silently never came back.
     *
     * Persisting first removes the race outright rather than narrowing it: the restart is only
     * ever issued once the value the service is about to read is already committed, so there
     * is no interleaving in which the fresh instance can read a stale value. Every control
     * routes through here, not just the master toggle -- any preference write can be the one
     * that has to bring a stopped service back (e.g. widening the network scope, or adding the
     * SSID the device is currently on, while HIDDEN is in effect from being out of scope).
     */
    fun applyChange(persist: suspend () -> Unit) {
        pendingBaselineSequence = runtimeReport.sequence
        coroutineScope.launch {
            persist()
            ensureServiceRunning(context)
        }
    }

    val controlsEnabled = preferences.masterToggleEnabled && !isPending

    var locationPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    // Requests FINE and COARSE together, not FINE alone: Android 12+ lets the user grant
    // only COARSE even when an app asks for FINE, and (separately from that OS behavior)
    // lint's CoarseFineLocation check requires an app that wants FINE to declare/request
    // COARSE alongside it. This app has no use for coarse-only location -- reading the
    // connected SSID (Stage 4) needs FINE -- so [locationPermissionGranted] below only ever
    // reflects the FINE grant.
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        locationPermissionGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        // The grant almost always lands *after* the service has already been running and
        // watching the current WiFi network for a while -- this request is only made at the
        // moment the user picks SSID whitelisting, long after startup. The capabilities object
        // the service is holding for that network was redacted when the platform delivered it,
        // and the platform will not deliver another one just because this app's permissions
        // changed, so without telling it the SSID stays unreadable for as long as the device
        // stays on that network: exactly the setting the user just turned on, permanently
        // reporting "waiting for a whitelisted Wi-Fi network." See [LocationPermissionStatus].
        LocationPermissionStatus.report(locationPermissionGranted)
    }

    var newSsidText by rememberSaveable { mutableStateOf("") }
    var customHostText by rememberSaveable(preferences.pingTargetHost) {
        mutableStateOf(
            if (isPresetHost(preferences.pingTargetHost)) "" else preferences.pingTargetHost,
        )
    }
    var customHostError by rememberSaveable { mutableStateOf(false) }
    // Seeded from whether the *persisted* host is already a custom one (so reopening the
    // screen with a saved custom host shows the field right away), but settable
    // independently of that -- selecting "Custom" in the dropdown reveals the field before
    // anything is actually saved, and picking a preset hides it again immediately.
    var showCustomHostInput by rememberSaveable(preferences.pingTargetHost) {
        mutableStateOf(!isPresetHost(preferences.pingTargetHost))
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Content draws behind the status/navigation bars under enableEdgeToEdge()
                // by design -- this is what keeps it from actually sitting under them (and,
                // at the bottom, out of the way of the system gesture-nav swipe area, which
                // it was otherwise competing with for touch input).
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // A live duplicate of the status-bar icon itself, driven straight from
            // PingdIconDisplay -- the same state PingdNotificationController updates
            // every time it changes the real notification's icon. Sits above the title
            // deliberately: it's a glanceable preview of the thing this whole screen
            // configures, not a setting itself, so it reads before any of them.
            ScannerPreview()

            // The live rolling graphs of what the probes have actually been doing (ping
            // success % and latency), directly under the preview and above everything that
            // configures them -- same reasoning as the preview's placement: these report on
            // the thing this screen configures, they aren't settings themselves.
            HistoryGraphs()

            // The two settings that directly govern what the preview and the graphs just
            // above are showing -- pacing decides how the tracer cycle above them runs, and
            // the window decides how far back the graphs above them look. Kept right under
            // what they affect rather than buried with the rest of the settings below, and
            // still gated on the master toggle like every other setting here: unlike the
            // graphs' own reset action, these change how the *service* behaves, not just what
            // is currently on screen, so there is nothing for them to affect while it is off.
            Column(
                modifier = Modifier.alpha(if (controlsEnabled) 1f else DISABLED_ALPHA),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // --- Step delay (ping pacing) ---
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "Ping pacing", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "The wait between every step of the tracer's cycle. " +
                            "Lower paces probes closer together; 0 is back-to-back with no added wait.",
                        style = MaterialTheme.typography.bodySmall,
                    )

                    // Local drag position, separate from the persisted value: committing on
                    // every onValueChange tick would lock the whole panel (via applyChange's
                    // isPending) for the length of the drag gesture, not just its result. Keyed
                    // on the persisted value so an external change (e.g. a future reset action)
                    // is reflected, without a live drag being clobbered by an unrelated
                    // recomposition in between.
                    val stepDelaySlider = remember(preferences.stepDelayMs) {
                        SliderState(
                            value = preferences.stepDelayMs.toFloat(),
                            trackRange = PingdPreferences.STEP_DELAY_RANGE_MS.first.toFloat()..
                                PingdPreferences.STEP_DELAY_RANGE_MS.last.toFloat(),
                        )
                    }
                    val sliderPosition = stepDelaySlider.value
                    Slider(
                        state = stepDelaySlider,
                        onValueChange = { stepDelaySlider.value = it },
                        onValueChangeFinished = {
                            applyChange { repository.setStepDelayMs(stepDelaySlider.value.toLong()) }
                        },
                        enabled = controlsEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(TAG_STEP_DELAY_SLIDER),
                    )
                    Text(
                        text = if (sliderPosition.toLong() <= 0L) {
                            "Free wheeling (0 ms)"
                        } else {
                            "${sliderPosition.toLong()} ms"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                HorizontalDivider()

                // --- History window (shared by both graphs above) ---
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "History window", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "How far back the graphs above reach. One window for both of " +
                            "them, and for the ping-success percentage.",
                        style = MaterialTheme.typography.bodySmall,
                    )

                    // Same local-drag-position pattern as the pacing slider above, and for the
                    // same reason: committing mid-drag would lock the panel for the whole
                    // gesture rather than for its result.
                    val windowSlider = remember(preferences.historyWindowMs) {
                        SliderState(
                            value = historyWindowMinutes(preferences.historyWindowMs).toFloat(),
                            // Whole minutes only: the slider's own step count, rather than
                            // rounding an arbitrary float afterwards, is what makes the value
                            // under the thumb and the value that gets persisted the same number.
                            steps = HISTORY_WINDOW_SLIDER_STEPS,
                            trackRange = HISTORY_WINDOW_MINUTES_RANGE,
                        )
                    }
                    val windowSliderMinutes = windowSlider.value
                    Slider(
                        state = windowSlider,
                        onValueChange = { windowSlider.value = it },
                        onValueChangeFinished = {
                            applyChange {
                                repository.setHistoryWindowMs(
                                    windowSlider.value.roundToInt() *
                                        PingdPreferences.HISTORY_WINDOW_STEP_MS,
                                )
                            }
                        },
                        enabled = controlsEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(TAG_HISTORY_WINDOW_SLIDER),
                    )
                    Text(
                        text = describeDuration(
                            windowSliderMinutes.roundToInt() * PingdPreferences.HISTORY_WINDOW_STEP_MS,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Text(text = "Ping'd status settings", style = MaterialTheme.typography.titleLarge)

            SettingsToggleRow(
                title = "Enable Ping'd status icon",
                description = "Master on/off switch for the whole feature.",
                checked = preferences.masterToggleEnabled,
                enabled = !isPending,
                tag = TAG_MASTER_TOGGLE,
                onCheckedChange = { enabled ->
                    applyChange { repository.setMasterToggleEnabled(enabled) }
                },
            )

            // Micro-log transparency: what the service has actually confirmed about itself
            // right now -- starting up, looking for a whitelisted SSID, a probe failing,
            // hidden, and so on -- for a user who wants more detail than the icon alone
            // conveys. Every value this can show corresponds to a real transition the service
            // made (see PingdActivityStatus's doc); nothing is filled in by default, which is
            // why there is no line at all until the first one arrives.
            activityStatus?.let { status ->
                Text(
                    text = "Status: " + status.describe(context),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(TAG_STATUS_LINE),
                )
            }

            Column(
                modifier = Modifier.alpha(if (controlsEnabled) 1f else DISABLED_ALPHA),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // --- Network scope ---
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "Network scope", style = MaterialTheme.typography.titleMedium)

                    NetworkScopeDropdown(
                        selected = preferences.networkScope,
                        enabled = controlsEnabled,
                        onSelect = { scope ->
                            // Per spec: ACCESS_FINE_LOCATION is requested only at the point
                            // the user actually turns SSID whitelisting on, never up front.
                            // Reading the live SSID to match against this list is Stage 4's
                            // job; this request just gets the permission in place ahead of
                            // that, exactly when the user opts into needing it.
                            if (scope == NetworkScope.SSID_WHITELIST && !locationPermissionGranted) {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ),
                                )
                            }
                            applyChange { repository.setNetworkScope(scope) }
                        },
                    )

                    if (preferences.networkScope == NetworkScope.SSID_WHITELIST) {
                        SsidWhitelistEditor(
                            ssids = preferences.ssidWhitelist,
                            enabled = controlsEnabled,
                            newSsidText = newSsidText,
                            onNewSsidTextChange = { newSsidText = it },
                            onAdd = {
                                val trimmed = newSsidText.trim()
                                if (trimmed.isNotEmpty() && trimmed !in preferences.ssidWhitelist) {
                                    applyChange {
                                        repository.setSsidWhitelist(preferences.ssidWhitelist + trimmed)
                                    }
                                    newSsidText = ""
                                }
                            },
                            onRemove = { ssid ->
                                applyChange {
                                    repository.setSsidWhitelist(preferences.ssidWhitelist - ssid)
                                }
                            },
                        )
                    }
                }

                SettingsToggleRow(
                    title = "Hide icon when out of scope",
                    description = "Otherwise the icon stays visible, dimmed, while enabled but out of scope.",
                    checked = preferences.hideWhenDisabled,
                    enabled = controlsEnabled,
                    tag = TAG_HIDE_WHEN_DISABLED_TOGGLE,
                    onCheckedChange = { hide ->
                        applyChange { repository.setHideWhenDisabled(hide) }
                    },
                )

                HorizontalDivider()

                // --- Ping target host ---
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "Ping target host", style = MaterialTheme.typography.titleMedium)

                    PingTargetDropdown(
                        host = preferences.pingTargetHost,
                        enabled = controlsEnabled,
                        onSelectPreset = { host ->
                            showCustomHostInput = false
                            applyChange { repository.setPingTargetHost(host) }
                        },
                        onSelectCustom = { showCustomHostInput = true },
                    )

                    // Only shown once "Custom" is actually the active selection -- not
                    // always-visible plumbing for a preset the dropdown already covers.
                    if (showCustomHostInput) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = customHostText,
                                onValueChange = {
                                    customHostText = it
                                    customHostError = false
                                },
                                label = { Text("Custom hostname") },
                                isError = customHostError,
                                singleLine = true,
                                enabled = controlsEnabled,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag(TAG_PING_TARGET_CUSTOM_INPUT),
                            )
                            Button(
                                enabled = controlsEnabled,
                                onClick = {
                                    val trimmed = customHostText.trim()
                                    if (isValidHostname(trimmed)) {
                                        customHostError = false
                                        applyChange { repository.setPingTargetHost(trimmed) }
                                    } else {
                                        customHostError = true
                                    }
                                },
                                modifier = Modifier.testTag(TAG_PING_TARGET_CUSTOM_SAVE),
                            ) {
                                Text("Save")
                            }
                        }
                        if (customHostError) {
                            Text(
                                text = "Enter a valid hostname (e.g. probe.example.com).",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            Text(
                text = "Version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * A titled on/off row shared by the master toggle and "hide when out of scope." Both the
 * label/description [Column] and the [Switch] live in a `fillMaxWidth` [Row] with the text
 * column given `Modifier.weight(1f)` — that's what makes every row's switch line up at the
 * same x position regardless of how long its description text is, and what keeps a long
 * description wrapping within its own column instead of shoving the switch off the edge of
 * the screen (the previous layout used `Arrangement.SpaceBetween` with an unconstrained
 * text column, which did exactly that once a description got long enough).
 */
@Composable
private fun SettingsToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, onValueChange = onCheckedChange)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp)
                .alpha(if (enabled) 1f else DISABLED_ALPHA),
        ) {
            Text(text = title)
            Text(text = description, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NetworkScopeDropdown(
    selected: NetworkScope,
    enabled: Boolean,
    onSelect: (NetworkScope) -> Unit,
) {
    val options = listOf(
        Triple(NetworkScope.WIFI_ONLY, "Wi-Fi only", TAG_SCOPE_WIFI_ONLY),
        Triple(NetworkScope.ANY_CONNECTION, "Any connection (Wi-Fi + cellular) (default)", TAG_SCOPE_ANY_CONNECTION),
        Triple(NetworkScope.CELLULAR_ONLY, "Cellular only", TAG_SCOPE_CELLULAR_ONLY),
        Triple(NetworkScope.SSID_WHITELIST, "Specific Wi-Fi networks (SSID whitelist)", TAG_SCOPE_SSID_WHITELIST),
    )
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.first { it.first == selected }.second

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .testTag(TAG_NETWORK_SCOPE_DROPDOWN),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (scope, label, tag) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onSelect(scope)
                    },
                    modifier = Modifier.testTag(tag),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PingTargetDropdown(
    host: String,
    enabled: Boolean,
    onSelectPreset: (String) -> Unit,
    onSelectCustom: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = when (host) {
        ProbeTarget.DEFAULT_HOST -> "Cloudflare (${ProbeTarget.DEFAULT_HOST})"
        ProbeTarget.ALTERNATE_HOST -> "Google (${ProbeTarget.ALTERNATE_HOST})"
        else -> "Custom ($host)"
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .testTag(TAG_PING_TARGET_DROPDOWN),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Cloudflare (${ProbeTarget.DEFAULT_HOST})") },
                onClick = {
                    expanded = false
                    onSelectPreset(ProbeTarget.DEFAULT_HOST)
                },
                modifier = Modifier.testTag(TAG_PING_TARGET_DEFAULT),
            )
            DropdownMenuItem(
                text = { Text("Google (${ProbeTarget.ALTERNATE_HOST})") },
                onClick = {
                    expanded = false
                    onSelectPreset(ProbeTarget.ALTERNATE_HOST)
                },
                modifier = Modifier.testTag(TAG_PING_TARGET_ALTERNATE),
            )
            DropdownMenuItem(
                text = { Text("Custom") },
                onClick = {
                    // Selecting "Custom" alone doesn't persist anything until the user
                    // actually enters and saves a valid hostname below -- there's nothing
                    // valid to fall back to otherwise. It does reveal the input, though.
                    expanded = false
                    onSelectCustom()
                },
                modifier = Modifier.testTag(TAG_PING_TARGET_CUSTOM_OPTION),
            )
        }
    }
}

@Composable
private fun SsidWhitelistEditor(
    ssids: Set<String>,
    enabled: Boolean,
    newSsidText: String,
    onNewSsidTextChange: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(start = 16.dp, top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "Whitelisted networks", style = MaterialTheme.typography.bodyMedium)
        if (ssids.isEmpty()) {
            Text(text = "No networks added yet.", style = MaterialTheme.typography.bodySmall)
        }
        // A plain Column + forEach, not a LazyColumn: this list is nested inside the
        // screen's own `verticalScroll` (a realistic SSID whitelist is a handful of
        // entries, not a dataset that needs virtualization), and nesting one scrollable
        // inside another is exactly what Compose disallows -- a LazyColumn measured with
        // the infinite height a `verticalScroll` parent hands its child throws at runtime.
        ssids.toList().forEach { ssid ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = ssid)
                TextButton(
                    onClick = { onRemove(ssid) },
                    enabled = enabled,
                    modifier = Modifier.testTag(ssidRemoveButtonTag(ssid)),
                ) {
                    Text("Remove")
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = newSsidText,
                onValueChange = onNewSsidTextChange,
                label = { Text("SSID") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .testTag(TAG_SSID_INPUT),
            )
            Button(onClick = onAdd, enabled = enabled, modifier = Modifier.testTag(TAG_SSID_ADD_BUTTON)) {
                Text("Add")
            }
        }
    }
}

private fun isPresetHost(host: String): Boolean =
    host == ProbeTarget.DEFAULT_HOST || host == ProbeTarget.ALTERNATE_HOST

/**
 * Called after every preference write on this screen, not just the master toggle's.
 * [PingdStatusService] tears itself down completely (`stopSelf()`) on any transition to
 * `HIDDEN` -- once that's happened, writing a new preference value alone does nothing, since
 * there's no running service left to observe the change; only [Context.startForegroundService]
 * makes Android deliver a fresh `onStartCommand`, which is what actually re-evaluates
 * visibility against the new preferences and can bring the service back. Safe to call
 * unconditionally (including from a change that will resolve to HIDDEN again) --
 * `onStartCommand`'s own preferences/connectivity observation is idempotent and figures out
 * the real answer regardless of whether this call was actually necessary.
 *
 * Must only be called once the write it is meant to make the service notice has actually
 * completed -- see `applyChange` above for why calling it any earlier is a race, not just an
 * ordering preference.
 */
private fun ensureServiceRunning(context: Context) {
    ContextCompat.startForegroundService(context, PingdStatusService.createStartIntent(context))
}
