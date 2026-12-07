package app.metro.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import app.metro.core.model.SoundPlayer
import app.metro.core.model.UiSound
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Procedurally synthesised UI sound player shared by `:app` and `:phone` (no bundled proprietary audio assets).
 * Renders short 16-bit mono 44.1 kHz WAVs under `cacheDir/sounds` and plays them off the main thread.
 */
open class CoreSoundPlayer(
    context: Context,
    soundsEnabled: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val audioUsage: Int = AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
) : SoundPlayer {
    private val cacheDir = context.cacheDir

    private class Bank(val pool: SoundPool) {
        val ids = ConcurrentHashMap<UiSound, Int>()
        val loaded: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        @Volatile var released = false
    }

    @Volatile private var bank: Bank? = null
    @Volatile private var soundsOn = true
    @Volatile private var lastFocusMs = 0L

    private val player = Dispatchers.IO.limitedParallelism(1)

    init {
        scope.launch { soundsEnabled.collect { soundsOn = it } }
        bank()
    }

    @Synchronized
    private fun bank(): Bank = bank ?: newBank().also { bank = it }

    private fun newBank(): Bank {
        val pool = SoundPool.Builder()
            .setMaxStreams(4)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(audioUsage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        val b = Bank(pool)
        pool.setOnLoadCompleteListener { _, sampleId, status -> if (status == 0) b.loaded.add(sampleId) }
        scope.launch(Dispatchers.IO) {
            val dir = File(cacheDir, "sounds").apply { mkdirs() }
            for (sound in UiSound.entries) {
                val file = File(dir, "metro_v${VERSION}_${sound.name.lowercase()}.wav")
                if (!file.isFile || file.length() <= WAV_HEADER) {
                    val tmp = File(dir, file.name + ".tmp")
                    val written = runCatching { tmp.writeBytes(wav(SoundSynth.render(sound))) }.isSuccess
                    if (!written || !tmp.renameTo(file)) continue
                }
                val id = synchronized(this@CoreSoundPlayer) {
                    if (b.released) return@launch
                    pool.load(file.path, 1)
                }
                if (id != 0) b.ids[sound] = id
            }
        }
        return b
    }

    @Synchronized
    fun release() {
        val b = bank ?: return
        bank = null
        b.released = true
        b.pool.release()
    }

    override fun play(sound: UiSound) {
        if (!soundsOn) return
        if (sound == UiSound.FOCUS) {
            val now = SystemClock.uptimeMillis()
            if (now - lastFocusMs < FOCUS_MIN_INTERVAL_MS) return
            lastFocusMs = now
        }
        scope.launch(player) {
            val b = bank()
            val id = b.ids[sound] ?: return@launch
            if (id !in b.loaded) return@launch
            synchronized(this@CoreSoundPlayer) { if (!b.released) b.pool.play(id, 1f, 1f, 1, 0, 1f) }
        }
    }

    private companion object {
        const val VERSION = 1
        const val WAV_HEADER = 44L
        const val FOCUS_MIN_INTERVAL_MS = 40L

        fun wav(samples: ShortArray): ByteArray {
            val dataBytes = samples.size * 2
            val buf = ByteBuffer.allocate(WAV_HEADER.toInt() + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
            buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(SoundSynth.RATE).putInt(SoundSynth.RATE * 2).putShort(2).putShort(16)
            buf.put("data".toByteArray()).putInt(dataBytes)
            for (s in samples) buf.putShort(s)
            return buf.array()
        }
    }
}

object SoundSynth {
    const val RATE = 44_100

    fun render(sound: UiSound): ShortArray = recipe(sound).toPcm()

    private fun recipe(sound: UiSound): DoubleArray = when (sound) {
        UiSound.FOCUS -> tone(durMs = 28, f0 = 2600.0, f1 = 2400.0, decayMs = 5.0, amp = 0.16, noise = 0.04)
        UiSound.SELECT -> mix(
            tone(durMs = 70, f0 = 1500.0, f1 = 1100.0, decayMs = 14.0, amp = 0.28, noise = 0.08),
            tone(durMs = 70, f0 = 520.0, f1 = 480.0, decayMs = 22.0, amp = 0.16),
        )
        UiSound.BACK -> tone(durMs = 90, f0 = 950.0, f1 = 520.0, decayMs = 24.0, amp = 0.26, noise = 0.05)
        UiSound.PANE -> whoosh(durMs = 190, cut0 = 0.04, cut1 = 0.18, amp = 0.30)
        UiSound.FLYOUT_OPEN -> mix(
            whoosh(durMs = 150, cut0 = 0.05, cut1 = 0.22, amp = 0.26),
            tone(durMs = 150, f0 = 620.0, f1 = 940.0, decayMs = 60.0, amp = 0.07, attackMs = 30.0),
        )
        UiSound.FLYOUT_CLOSE -> mix(
            whoosh(durMs = 130, cut0 = 0.20, cut1 = 0.04, amp = 0.24),
            tone(durMs = 130, f0 = 900.0, f1 = 600.0, decayMs = 45.0, amp = 0.06, attackMs = 10.0),
        )
        UiSound.LAUNCH -> mix(
            whoosh(durMs = 240, cut0 = 0.05, cut1 = 0.30, amp = 0.24),
            tone(durMs = 220, f0 = 440.0, f1 = 1320.0, decayMs = 90.0, amp = 0.16, attackMs = 25.0),
        )
    }

    private fun tone(
        durMs: Int, f0: Double, f1: Double, decayMs: Double, amp: Double,
        noise: Double = 0.0, attackMs: Double = 1.5,
    ): DoubleArray {
        val n = RATE * durMs / 1000
        val out = DoubleArray(n)
        val rnd = Random(durMs * 31 + f0.toInt())
        var phase = 0.0
        val attack = attackMs * RATE / 1000
        val decay = decayMs * RATE / 1000
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val f = f0 + (f1 - f0) * t
            phase += 2 * PI * f / RATE
            val env = (i / attack).coerceAtMost(1.0) * exp(-i / decay) * fadeTail(i, n)
            val click = if (noise > 0) noise * (rnd.nextDouble() * 2 - 1) * exp(-i / (RATE * 0.0015)) else 0.0
            out[i] = amp * env * sin(phase) + click
        }
        return out
    }

    private fun whoosh(durMs: Int, cut0: Double, cut1: Double, amp: Double): DoubleArray {
        val n = RATE * durMs / 1000
        val out = DoubleArray(n)
        val rnd = Random(durMs * 17 + (cut0 * 1000).toInt())
        var lp = 0.0
        var lp2 = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val a = cut0 + (cut1 - cut0) * t
            lp += a * ((rnd.nextDouble() * 2 - 1) - lp)
            lp2 += a * (lp - lp2)
            val env = sin(PI * t).let { it * it }
            out[i] = amp * 4 * env * lp2
        }
        return out
    }

    private fun fadeTail(i: Int, n: Int): Double {
        val tail = RATE * 0.004
        return ((n - i) / tail).coerceAtMost(1.0)
    }

    private fun mix(a: DoubleArray, b: DoubleArray): DoubleArray =
        DoubleArray(maxOf(a.size, b.size)) { (a.getOrElse(it) { 0.0 }) + (b.getOrElse(it) { 0.0 }) }

    private fun DoubleArray.toPcm(): ShortArray =
        ShortArray(size) { (this[it].coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort() }
}
