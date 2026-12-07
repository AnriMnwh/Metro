package app.metro.launcher.audio

import android.content.Context
import android.media.AudioAttributes
import app.metro.core.audio.CoreSoundPlayer
import app.metro.launcher.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

typealias SoundSynth = app.metro.core.audio.SoundSynth

class SynthSoundPlayer(
    context: Context,
    settings: SettingsStore,
    scope: CoroutineScope,
) : CoreSoundPlayer(
    context = context,
    soundsEnabled = settings.prefs.map { it.soundsOn }.distinctUntilChanged(),
    scope = scope,
    audioUsage = AudioAttributes.USAGE_GAME,
)
