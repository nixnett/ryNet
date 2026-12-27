@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.yzewe.rynet.vpn

import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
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
import dev.yzewe.rynet.data.pinnedBy
import dev.yzewe.rynet.ui.Glyph
import dev.yzewe.rynet.ui.PillButton
import dev.yzewe.rynet.ui.RynetTheme
import dev.yzewe.rynet.ui.ServerTile
import dev.yzewe.rynet.ui.Springs
import dev.yzewe.rynet.ui.enter
import dev.yzewe.rynet.ui.inner
import dev.yzewe.rynet.ui.rememberEnterStart
import dev.yzewe.rynet.ui.sheetFooter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFormat(PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        }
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

    override fun finish() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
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
    var closing by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val slide = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            slide.animateTo(0f, tween(240, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }

    LaunchedEffect(Unit) {
        scope.launch { slide.animateTo(1f, tween(300, easing = FastOutSlowInEasing)) }
        RynetService.settle(app)
        vpn = VpnState.load(app)
        selected = Subs.active(app)
        groups = withContext(Dispatchers.IO) {
            Subs.list(app).mapNotNull { sub ->
                val all = Subs.profiles(app, sub.id)
                val usable = all.filter { it.usable }
                val pinned = all.pinnedBy(settings.pinned(sub.id)).filter { it.usable }
                val ordered = (pinned + usable).distinctBy { it.remarks }
                if (ordered.isEmpty()) null else PickerGroup(sub, ordered, Pings.forSub(app, sub.id))
            }
        }
    }
    LaunchedEffect(close) { if (close > 0L) dismiss() }
    BackHandler(enabled = !closing) { dismiss() }

    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val windowH = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val cap = if (windowH > 0.dp) minOf(824.dp, windowH - statusTop - 56.dp) else 824.dp
    val shiftPx = with(density) { (windowH + 32.dp).toPx() }
    val shape = MaterialTheme.shapes.extraLarge.copy(bottomStart = CornerSize(0), bottomEnd = CornerSize(0))
    val sheetBg = c.surfaceContainerLow
    val p = slide.value.coerceIn(0f, 1f)
    val topAlpha by animateFloatAsState(if (list.canScrollBackward) 1f else 0f, tween(160), label = "top")
    val bottomAlpha by animateFloatAsState(if (list.canScrollForward || vpn.status.active) 1f else 0f, tween(160), label = "bottom")

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * p))
                .pointerInput(Unit) { detectTapGestures { dismiss() } }
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { translationY = (1f - p) * shiftPx }
                .clip(shape)
                .background(sheetBg)
                .heightIn(max = cap)
                .navigationBarsPadding()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(Modifier.width(32.dp).height(4.dp).background(c.onSurfaceVariant.copy(alpha = 0.4f), CircleShape))
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.servers_title),
                    color = c.onSurface,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            PickerDivider(topAlpha)
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .clipToBounds()
            ) {
                val loaded = groups
                when {
                    loaded == null -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.size(44.dp))
                    }

                    loaded.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.control_no_servers),
                            color = c.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }

                    else -> PickerServers(
                        groups = loaded,
                        selected = selected,
                        settings = settings,
                        list = list
                    ) { sel ->
                        onPick(sel)
                        close++
                    }
                }
            }
            PickerDivider(bottomAlpha)
            Box(Modifier.fillMaxWidth()) {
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
                            container = c.errorContainer,
                            contentColor = c.onErrorContainer,
                            leading = { Icon(Glyph.Power, null, modifier = Modifier.size(20.dp)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerServers(
    groups: List<PickerGroup>,
    selected: Selection?,
    settings: Settings,
    list: LazyListState,
    onPick: (Selection) -> Unit
) {
    val placement = remember { Springs.spatial<IntOffset>() }
    val since = rememberEnterStart()
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        var row = 0
        groups.forEach { group ->
            item(key = "header:" + group.sub.id) {
                Text(
                    group.sub.title,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp)
                )
            }
            val base = row
            row += group.profiles.size
            itemsIndexed(group.profiles, key = { _, p -> group.sub.id + "\u001f" + p.remarks }) { j, p ->
                ServerTile(
                    p = p,
                    ping = group.pings.results[p.remarks],
                    error = group.pings.errors[p.remarks],
                    selected = selected?.let { s ->
                        s.sub == group.sub.id && (s.profile == p.remarks || Profile.parentOf(s.profile) == p.remarks)
                    } == true,
                    wide = true,
                    info = settings.serverInfo,
                    modifier = Modifier.animateItem(placementSpec = placement).enter(base + j, since),
                    waiting = group.pings.waiting(p.remarks)
                ) {
                    onPick(Selection(group.sub.id, p.remarks))
                }
            }
        }
    }
}

@Composable
private fun PickerDivider(alpha: Float) {
    Box(Modifier.fillMaxWidth().height(1.dp).graphicsLayer { this.alpha = alpha }, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .graphicsLayer {
                    scaleX = 0.94f + 0.06f * alpha
                    scaleY = 20f - 19f * alpha
                }
                .background(MaterialTheme.colorScheme.inner, RoundedCornerShape(20.dp * (1f - alpha)))
        )
    }
}
