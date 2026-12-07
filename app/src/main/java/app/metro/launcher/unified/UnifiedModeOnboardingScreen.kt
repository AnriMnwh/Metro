package app.metro.launcher.unified

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.metro.core.system.DeviceHardwareSnapshot
import app.metro.core.system.MetroExperienceMode
import app.metro.core.ui.MetroFonts
import app.metro.core.ui.MetroPalette
import app.metro.core.ui.contentOnSurface

/**
 * Step 0 Unified Experience Selector — runs on first launch (or whenever re-opened from Settings).
 * Automatically detects Gaming Handheld, Phone/Foldable, or Phone + Controller, highlights the recommended path,
 * and supports both touch and high-contrast D-pad / A / B controller navigation!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedModeOnboardingScreen(
    hardware: DeviceHardwareSnapshot,
    currentPrefs: UnifiedPrefs,
    accentColor: Color = MetroPalette.DefaultCyan,
    onCancel: (() -> Unit)? = null,
    onConfirm: (mode: MetroExperienceMode, hybridInstantSwitch: Boolean, syncTheme: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val topInset = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var userEditedSelection by remember { mutableStateOf(false) }
    var selectedMode by remember {
        mutableStateOf(if (currentPrefs.modeChosen) currentPrefs.experienceMode else hardware.recommendedMode)
    }
    LaunchedEffect(hardware.recommendedMode) {
        if (!currentPrefs.modeChosen && !userEditedSelection) {
            selectedMode = hardware.recommendedMode
        }
    }
    var hybridInstant by remember { mutableStateOf(currentPrefs.hybridInstantSwitch) }
    var syncTheme by remember { mutableStateOf(currentPrefs.syncThemeAndWeather) }

    val initialCardRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { initialCardRequester.requestFocus() }
    }

    val cancelHandler = if (currentPrefs.modeChosen) onCancel else null
    BackHandler(enabled = cancelHandler != null) {
        cancelHandler?.invoke()
    }

    val titleStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Light, fontSize = 44.sp, lineHeight = 48.sp, color = Color.White)
    val sectionStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.8.sp, color = accentColor)
    val cardTitleStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = Color.White)
    val bodyStyle = TextStyle(fontFamily = MetroFonts.Selawik, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xCCFFFFFF))

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (cancelHandler != null && (ev.key == Key.ButtonB || ev.key == Key.Back || ev.key == Key.Escape)) {
                    if (ev.type == KeyEventType.KeyUp) cancelHandler()
                    true
                } else {
                    false
                }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = topInset + 14.dp, bottom = navBottom + 16.dp, start = 20.dp, end = 20.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText("WELCOME TO METRO", style = sectionStyle)
                    BasicText("choose your experience", style = titleStyle)
                    BasicText(
                        text = "Detected: ${hardware.hardwareLabel}",
                        style = bodyStyle.copy(color = accentColor),
                    )
                }
                if (cancelHandler != null) {
                    OnboardingChip(
                        text = "cancel",
                        selected = false,
                        accentColor = accentColor,
                        onClick = cancelHandler,
                    )
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val options = listOf(
                    MetroExperienceMode.HYBRID_AUTO,
                    MetroExperienceMode.PHONE_ONLY,
                    MetroExperienceMode.HANDHELD_ONLY,
                )
                for (mode in options) {
                    val isSelected = selectedMode == mode
                    val isRecommended = hardware.recommendedMode == mode
                    var focused by remember(mode) { mutableStateOf(false) }
                    val borderCol = when {
                        focused -> Color.White
                        isSelected -> accentColor
                        else -> Color(0x33FFFFFF)
                    }
                    val borderWidth = if (focused || isSelected) 2.5.dp else 1.dp
                    val cardAction = {
                        userEditedSelection = true
                        selectedMode = mode
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(if (isSelected) Modifier.focusRequester(initialCardRequester) else Modifier)
                            .background(if (isSelected) accentColor.copy(alpha = 0.18f) else Color(0xFF161616))
                            .border(borderWidth, borderCol)
                            .onFocusChanged { focused = it.isFocused }
                            .onPreviewKeyEvent { ev ->
                                if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter || ev.key == Key.Enter) {
                                    if (ev.type == KeyEventType.KeyDown) cardAction()
                                    true
                                } else {
                                    false
                                }
                            }
                            .clickable(onClick = cardAction)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(mode.label, style = cardTitleStyle, modifier = Modifier.weight(1f))
                            if (isRecommended) {
                                Box(
                                    Modifier
                                        .background(accentColor)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    BasicText(
                                        text = "RECOMMENDED",
                                        style = TextStyle(
                                            fontFamily = MetroFonts.Selawik,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 11.sp,
                                            color = contentOnSurface(accentColor),
                                        ),
                                    )
                                }
                            }
                        }
                        BasicText(mode.subtitle, style = bodyStyle)
                    }
                }

                if (selectedMode == MetroExperienceMode.HYBRID_AUTO) {
                    Spacer(Modifier.height(4.dp))
                    BasicText("CONTROLLER PLUG-IN BEHAVIOR", style = sectionStyle)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OnboardingChip(
                            text = "Instant auto-switch",
                            selected = hybridInstant,
                            accentColor = accentColor,
                            onClick = { hybridInstant = true },
                        )
                        OnboardingChip(
                            text = "Ask before switching",
                            selected = !hybridInstant,
                            accentColor = accentColor,
                            onClick = { hybridInstant = false },
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                var syncFocused by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF161616))
                        .border(if (syncFocused) 2.5.dp else 1.dp, if (syncFocused) Color.White else Color(0x33FFFFFF))
                        .onFocusChanged { syncFocused = it.isFocused }
                        .onPreviewKeyEvent { ev ->
                            if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter || ev.key == Key.Enter) {
                                if (ev.type == KeyEventType.KeyDown) syncTheme = !syncTheme
                                true
                            } else {
                                false
                            }
                        }
                        .clickable { syncTheme = !syncTheme }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        BasicText("Sync accent color & weather across modes", style = bodyStyle.copy(color = Color.White))
                        BasicText("Keep Phone Start and Handheld Dashboard themed together.", style = bodyStyle.copy(fontSize = 12.sp))
                    }
                    Box(
                        Modifier
                            .border(2.dp, if (syncTheme) accentColor else Color(0x88FFFFFF))
                            .background(if (syncTheme) accentColor else Color.Transparent)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        BasicText(
                            text = if (syncTheme) "ON" else "OFF",
                            style = TextStyle(
                                fontFamily = MetroFonts.Selawik,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = if (syncTheme) contentOnSurface(accentColor) else Color.White,
                            ),
                        )
                    }
                }
            }

            var continueFocused by remember { mutableStateOf(false) }
            val confirmAction = { onConfirm(selectedMode, hybridInstant, syncTheme) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(accentColor)
                    .border(if (continueFocused) 3.dp else 0.dp, if (continueFocused) Color.White else Color.Transparent)
                    .onFocusChanged { continueFocused = it.isFocused }
                    .onPreviewKeyEvent { ev ->
                        if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter || ev.key == Key.Enter) {
                            if (ev.type == KeyEventType.KeyDown) confirmAction()
                            true
                        } else {
                            false
                        }
                    }
                    .clickable(onClick = confirmAction)
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = "continue with ${selectedMode.label} →",
                    style = TextStyle(
                        fontFamily = MetroFonts.Selawik,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        color = contentOnSurface(accentColor),
                    ),
                )
            }
        }
    }
}

@Composable
private fun OnboardingChip(
    text: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val borderCol = when {
        focused -> Color.White
        selected -> accentColor
        else -> Color(0x99FFFFFF)
    }
    Box(
        Modifier
            .background(if (selected) accentColor else Color.Transparent)
            .border(if (focused) 2.5.dp else 1.5.dp, borderCol)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.key == Key.ButtonA || ev.key == Key.DirectionCenter || ev.key == Key.Enter) {
                    if (ev.type == KeyEventType.KeyDown) onClick()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        BasicText(
            text = text,
            style = TextStyle(
                fontFamily = MetroFonts.Selawik,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = if (selected) contentOnSurface(accentColor) else Color.White,
            ),
        )
    }
}
