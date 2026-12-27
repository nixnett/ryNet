@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.yzewe.rynet.vpn

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.Diag
import dev.yzewe.rynet.data.Pings
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.Selection
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Sub
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.data.ThemeMode
import dev.yzewe.rynet.data.Usage
import dev.yzewe.rynet.data.VpnState
import dev.yzewe.rynet.ui.AppSheet
import dev.yzewe.rynet.ui.Glyph
import dev.yzewe.rynet.ui.PillButton
import dev.yzewe.rynet.ui.RynetTheme
import dev.yzewe.rynet.ui.ServerTile
import dev.yzewe.rynet.ui.sheetFooter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ControlPickerActivity : ComponentActivity() {
    private var chosen: Selection? = null
    private var consentPending: Selection? = null

    private val consentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val sel = consentPending
        consentPending = null
        if (res.resultCode == RESULT_OK && sel != null) RynetService.connect(this, sel)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            val sub = savedInstanceState.getString(KEY_SUB)
            val profile = savedInstanceState.getString(KEY_PROFILE)
            if (sub != null && profile != null) consentPending = Selection(sub, profile)
        }
        if (!Settings.load(this).remoteControl) {
            finish()
            return
        }
        Control.applyMode(this, intent)
        if (consentPending != null) return
        setContent {
            val settings = remember { Settings.load(this) }
            val dark = when (settings.theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark, ThemeMode.Amoled -> true
            }
            RynetTheme(
                dynamic = settings.wallpaperColors,
                dark = dark,
                amoled = settings.theme == ThemeMode.Amoled,
                seed = settings.seedColor,
                monochrome = settings.monochrome,
                animate = false
            ) {
                ControlPicker(
                    settings = settings,
                    onPick = ::choose,
                    onDisconnect = { RynetService.disconnect(this, "remote") }
                ) { finishPick() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        consentPending?.let {
            outState.putString(KEY_SUB, it.sub)
            outState.putString(KEY_PROFILE, it.profile)
        }
    }

    private fun choose(sel: Selection) {
        val old = Settings.load(this)
        if (old.autoSelect) Settings.change(this, old, old.copy(autoSelect = false))
        Subs.select(this, sel)
        Usage.bump(this, sel)
        Diag.event(this, "remote", "action" to "picker")
        chosen = sel
    }

    private fun finishPick() {
        val sel = chosen
        chosen = null
        if (sel == null) {
            finish()
            return
        }
        val ask = RynetService.consent(this)
        if (ask != null) {
            consentPending = sel
            consentLauncher.launch(ask)
            return
        }
        RynetService.connect(this, sel)
        finish()
    }

    private companion object {
        const val KEY_SUB = "control_sub"
        const val KEY_PROFILE = "control_profile"
    }
}

private data class PickerGroup(val sub: Sub, val profiles: List<Profile>, val pings: Pings)

@Composable
private fun ControlPicker(
    settings: Settings,
    onPick: (Selection) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val app = remember(ctx) { ctx.applicationContext }
    var vpn by remember { mutableStateOf(VpnState.load(app)) }
    var selected by remember { mutableStateOf(Subs.active(app)) }
    var groups by remember { mutableStateOf<List<PickerGroup>?>(null) }
    var close by remember { mutableLongStateOf(0L) }
    val list = rememberLazyListState()

    LaunchedEffect(Unit) {
        RynetService.settle(app)
        vpn = VpnState.load(app)
        selected = Subs.active(app)
        groups = withContext(Dispatchers.IO) {
            Subs.list(app).mapNotNull { sub ->
                val profiles = Subs.profiles(app, sub.id).filter { it.usable }
                if (profiles.isEmpty()) null else PickerGroup(sub, profiles, Pings.forSub(app, sub.id))
            }
        }
    }

    AppSheet(
        title = stringResource(R.string.servers_title),
        onDismiss = onDismiss,
        dismissRequestId = close,
        topDivider = list.canScrollBackward,
        bottomDivider = list.canScrollForward || vpn.status.active,
        footer = {
            if (vpn.status.active) {
                Row(Modifier.sheetFooter()) {
                    PillButton(
                        stringResource(R.string.disconnect),
                        onClick = {
                            onDisconnect()
                            close++
                        },
                        modifier = Modifier.fillMaxWidth(),
                        accent = false,
                        container = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        leading = { Icon(Glyph.Power, null, modifier = Modifier.size(20.dp)) }
                    )
                }
            }
        }
    ) {
        val loaded = groups
        when {
            loaded == null -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator(Modifier.size(44.dp))
            }

            loaded.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.control_no_servers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge
                )
            }

            else -> LazyColumn(
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                loaded.forEach { group ->
                    item(key = "header:" + group.sub.id) {
                        Text(
                            group.sub.title,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(group.profiles, key = { group.sub.id + "\u001f" + it.remarks }) { p ->
                        ServerTile(
                            p = p,
                            ping = group.pings.results[p.remarks],
                            error = group.pings.errors[p.remarks],
                            selected = selected?.let { s -> s.sub == group.sub.id && (s.profile == p.remarks || Profile.parentOf(s.profile) == p.remarks) } == true,
                            wide = true,
                            info = settings.serverInfo,
                            modifier = Modifier,
                            waiting = group.pings.waiting(p.remarks)
                        ) {
                            onPick(Selection(group.sub.id, p.remarks))
                            close++
                        }
                    }
                }
            }
        }
    }
}
