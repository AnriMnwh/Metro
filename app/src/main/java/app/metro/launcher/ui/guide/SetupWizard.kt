package app.metro.launcher.ui.guide

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.metro.launcher.core.AppGraph
import app.metro.launcher.core.Feature
import app.metro.launcher.core.GuideTrigger
import app.metro.launcher.core.LauncherPrefs
import app.metro.launcher.core.LocalAppGraph
import app.metro.launcher.core.NavEvent
import app.metro.launcher.core.PadAction
import app.metro.launcher.core.effectiveGuideTrigger
import app.metro.launcher.core.isOn
import app.metro.launcher.input.FocusQuiet
import app.metro.launcher.input.FocusReturn
import app.metro.launcher.input.padInput
import app.metro.launcher.ui.components.FlyoutChoice
import app.metro.launcher.ui.components.FlyoutToggle
import app.metro.launcher.ui.components.FrameStyle
import app.metro.launcher.ui.components.PreviewHost
import app.metro.launcher.ui.components.rememberMetroInput
import app.metro.launcher.ui.components.contentOnAccent
import app.metro.launcher.ui.theme.LocalAccent
import app.metro.launcher.ui.theme.LocalSafeInsets
import app.metro.launcher.ui.theme.Metro
import app.metro.launcher.ui.theme.marginEnd
import app.metro.launcher.ui.theme.marginStart
import kotlinx.coroutines.launch

private enum class Step(val title: String, val body: String) {
    WELCOME(
        "Welcome to Metro",
        "Use the D-pad or left stick to move focus, A to open, B to go back, Start for a tile's menu, " +
            "Select or Y for Quick settings, and L1 / R1 to switch panes.",
    ),
    DEFAULT_LAUNCHER(
        "Make Metro your home",
        "Set Metro as your default launcher so Home always brings you back here.",
    ),
    BRIGHTNESS(
        "Control brightness",
        "Allow brightness control from Quick settings.",
    ),
    NOTIFICATIONS(
        "See your notifications",
        "Allow notification access to show notifications in Metro.",
    ),
    USAGE(
        "Play history & app sizes",
        "Allow usage access for play stats, app sizes, and double-tap Home.",
    ),
    LOOK(
        "Make it yours",
        "Pick an accent color and choose OLED black or a backdrop.",
    ),
    CONTROLLER(
        "Controller & Quick settings",
        "Pick a button hold for in-game Quick settings and optional controller auto-open.",
    ),
    CONTENT_TIPS(
        "Stores, feeds & games",
        "Add store apps, feeds, and ROM folders anytime in Launcher settings.",
    ),
}

private fun Step.isDone(graph: AppGraph): Boolean = when (this) {
    Step.DEFAULT_LAUNCHER -> graph.device.isDefaultHome()
    Step.BRIGHTNESS -> graph.device.canWriteSettings
    Step.NOTIFICATIONS -> graph.notifications.hasAccess
    Step.USAGE -> graph.usage.hasAccess
    Step.WELCOME, Step.LOOK, Step.CONTROLLER, Step.CONTENT_TIPS -> false
}

private fun Step.isDone(graph: AppGraph, prefs: LauncherPrefs): Boolean = when (this) {
    Step.CONTROLLER -> graph.isRp6 && !prefs.isOn(Feature.IN_GAME_GUIDE)
    else -> isDone(graph)
}

/**
 * First-run setup: one full-screen step at a time, each with Continue and Skip. Steps already satisfied are
 * skipped, and the checks re-run when the user returns from a system screen. Finishing sets `setupDone` and
 * emits [NavEvent.CloseOverlay]. B goes back one step.
 */
@Composable
fun SetupWizard(onEvent: (NavEvent) -> Unit) {
    val graph = LocalAppGraph.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resume = rememberResumeTick()
    val steps = Step.entries
    val prefs by graph.settings.prefs.collectAsStateWithLifecycle(LauncherPrefs())
    val activeSteps = remember { steps.indices.filter { !steps[it].isDone(graph, prefs) }.ifEmpty { steps.indices.toList() } }
    var index by rememberSaveable { mutableIntStateOf(0) }

    // Re-evaluated after a trip to Settings (resume) and whenever the user moves on.
    val done = remember(resume, index, prefs) { steps.map { it.isDone(graph, prefs) } }
    val current = (index until steps.size).firstOrNull { !done[it] }
    val emit by rememberUpdatedState(onEvent)

    fun stepBack() {
        val before = (0 until (current ?: index)).lastOrNull { !done[it] }
        if (before != null) index = before
    }
    BackHandler { stepBack() }

    LaunchedEffect(current == null) {
        if (current == null) {
            graph.settings.update { it.copy(setupDone = true) }
            emit(NavEvent.CloseOverlay)
        }
    }

    // Takes focus when opened and hands it back when closed, like MetroFlyout.
    val group = remember { FocusRequester() }
    val restore = remember { arrayOfNulls<FocusReturn.Ticket>(1) }
    val inputModes = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        restore[0] = FocusReturn.capture()
        withFrameNanos { }
        inputModes.requestInputMode(InputMode.Keyboard)
        FocusQuiet.hush()
        runCatching { group.requestFocus(FocusDirection.Enter) }
    }
    DisposableEffect(Unit) {
        onDispose { restore[0]?.let { r -> Handler(Looper.getMainLooper()).post { r.run() } } }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xF2000000))
            .padInput { action ->
                if (action == PadAction.BACK) {
                    stepBack()
                    true
                } else {
                    false
                }
            }
            .focusProperties { onExit = { if (requestedFocusDirection != FocusDirection.Enter) cancelFocusChange() } }
            .focusRequester(group)
            .focusGroup(),
    ) {
        if (current != null) {
            val step = steps[current]
            val stepNumber = (activeSteps.indexOf(current).takeIf { it >= 0 } ?: 0) + 1
            key(step) {
                StepPage(
                    step = step,
                    number = stepNumber,
                    total = activeSteps.size.coerceAtLeast(1),
                    prefs = prefs,
                    isRp6 = graph.isRp6,
                    guideEnabled = graph.guide.isEnabled,
                    onUpdate = { transform -> scope.launch { graph.settings.update(transform) } },
                    onEnableAccessibility = { graph.guide.openSettings() },
                    onContinue = {
                        when (step) {
                            Step.DEFAULT_LAUNCHER -> {
                                val activity = context.findActivity()
                                if (activity != null) graph.device.requestDefaultHome(activity) else graph.device.openHomeSettings()
                            }
                            Step.BRIGHTNESS -> graph.device.requestWriteSettings()
                            Step.NOTIFICATIONS -> graph.notifications.openAccessSettings()
                            Step.USAGE -> graph.usage.openAccessSettings()
                            Step.WELCOME, Step.LOOK, Step.CONTROLLER, Step.CONTENT_TIPS -> index = current + 1
                        }
                    },
                    onSkip = { index = current + 1 },
                    onFinishAll = { index = steps.size },
                )
            }
        }
    }
}

@Composable
private fun StepPage(
    step: Step,
    number: Int,
    total: Int,
    prefs: LauncherPrefs,
    isRp6: Boolean,
    guideEnabled: Boolean,
    onUpdate: ((LauncherPrefs) -> LauncherPrefs) -> Unit,
    onEnableAccessibility: () -> Unit,
    onContinue: () -> Unit,
    onSkip: () -> Unit,
    onFinishAll: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    val backdrops = LocalAppGraph.current.backdrops
    LaunchedEffect(Unit) {
        withFrameNanos { }
        inputModes.requestInputMode(InputMode.Keyboard)
        FocusQuiet.hush()
        runCatching { firstFocus.requestFocus() }
    }
    val safe = LocalSafeInsets.current
    val leftMargin = safe.marginStart(Metro.Dimens.LeftMargin)
    val rightMargin = safe.marginEnd(Metro.Dimens.LeftMargin)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val swatchColumns = if (maxWidth < 1168.dp) 5 else 10
        val buttonGap = Metro.Dimens.PanelSecondButtonX - Metro.Dimens.LeftMargin - Metro.Dimens.PanelButtonWidth
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = leftMargin, end = rightMargin, top = Metro.Dimens.PivotTop, bottom = 48.dp),
        ) {
            BasicText(
                text = "STEP $number OF $total",
                style = Metro.Type.SectionHeader.copy(color = Metro.Colors.TextSecondary),
            )
            Spacer(Modifier.height(16.dp))
            BasicText(text = step.title, style = Metro.Type.Pivot)
            Spacer(Modifier.height(32.dp))
            BasicText(
                text = if (step == Step.CONTROLLER && isRp6) {
                    "Choose which controller button or chord to hold to open Quick settings over a running game."
                } else {
                    step.body
                },
                style = Metro.Type.MenuTitle.copy(color = Metro.Colors.TextSecondary),
                modifier = Modifier.widthIn(max = 900.dp),
            )
            if (step == Step.LOOK) {
                Spacer(Modifier.height(32.dp))
                AccentSwatches(prefs.accentArgb, columns = swatchColumns, cell = 84.dp, gap = 14.dp) { argb ->
                    onUpdate { it.copy(accentArgb = argb) }
                }
                Spacer(Modifier.height(24.dp))
                Box(Modifier.widthIn(max = Metro.Dimens.MenuWidth)) {
                    FlyoutToggle("OLED black", prefs.oled) { on -> onUpdate { it.withOled(on, backdrops) } }
                }
            }
            if (step == Step.CONTROLLER) {
                Spacer(Modifier.height(24.dp))
                Box(Modifier.widthIn(max = Metro.Dimens.MenuWidth)) {
                    Column {
                        ControllerSettingsRows(prefs, isRp6, onUpdate)
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(buttonGap)) {
                val primaryLabel = if (step == Step.CONTENT_TIPS) "Finish" else "Continue"
                WizardButton(primaryLabel, filled = true, focusRequester = firstFocus, onClick = onContinue)
                if (step == Step.WELCOME) {
                    WizardButton("Skip setup", filled = false, onClick = onFinishAll)
                } else if (step == Step.CONTROLLER && !guideEnabled && (prefs.isOn(Feature.IN_GAME_GUIDE) || (!isRp6 && prefs.autoOpenOnController))) {
                    WizardButton("Accessibility", filled = false, onClick = onEnableAccessibility)
                } else if (step == Step.DEFAULT_LAUNCHER || step == Step.BRIGHTNESS || step == Step.NOTIFICATIONS || step == Step.USAGE) {
                    WizardButton("Skip", filled = false, onClick = onSkip)
                }
            }
        }
    }
}

/**
 * A 240x87 button in the panel-button style: accent fill for the main action, the menu-row grey otherwise, label in
 * the menu type, and the 3 px focus frame inside its bounds.
 */
@Composable
private fun WizardButton(label: String, filled: Boolean, focusRequester: FocusRequester? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .size(Metro.Dimens.PanelButtonWidth, Metro.Dimens.PanelButtonHeight)
            .then(rememberMetroInput(onClick = onClick, focusRequester = focusRequester, frame = FrameStyle.Inside, pressScale = false))
            .background(if (filled) LocalAccent.current else Metro.Colors.MenuRow),
        contentAlignment = Alignment.Center,
    ) {
        val color = if (filled) contentOnAccent(LocalAccent.current) else Metro.Colors.TextPrimary
        BasicText(text = label, style = Metro.Type.MenuLabel.copy(color = color), maxLines = 1)
    }
}

@Preview(widthDp = 1920, heightDp = 1080, backgroundColor = 0xFF000000, showBackground = true)
@Composable
private fun SetupWizardPreview() = PreviewHost { SetupWizard {} }
