package io.embodit.brushtip.platform

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import kotlin.random.Random

/**
 * The app's sounds (design `assets.sounds`, B24 / D15 / D51): one soft wooden "笃" when the ghost brush lifts off a
 * finished character (CC0 recordings, build/sound-sources.md), two variants in turn with +-5 % pitch, one instance at a
 * time. No ambient loop. Button feedback is the system's own tap. [setLevel] = mute + 小 / 中 / 大 (default 小 = 40 %).
 */
class Sound {
    private var pool: SoundPool? = null
    private val du = IntArray(2)
    private var loaded = 0
    private var next = 0
    private var stream = 0
    @Volatile private var gain = 0.4f
    @Volatile private var muted = false

    fun start(context: Context) {
        if (pool != null) return
        val p = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
        p.setOnLoadCompleteListener { _, _, status -> if (status == 0) loaded++ }
        runCatching {
            du[0] = context.assets.openFd("sounds/du.wav").use { p.load(it, 1) }
            du[1] = context.assets.openFd("sounds/du_2.wav").use { p.load(it, 1) }
        }.onFailure { BtLog.w("SOUND load failed: $it") }
        pool = p
        BtLog.i("SOUND ready")
    }

    fun setLevel(muted: Boolean, volume: Volume) {
        this.muted = muted
        gain = volume.gain
    }

    fun release() {
        runCatching { pool?.release() }
        pool = null
        loaded = 0
    }

    /** "笃": a character finished (design `charDone`). */
    fun done() {
        val p = pool ?: return
        if (muted || loaded < 2) return
        if (stream != 0) p.stop(stream)
        val id = du[next]
        next = (next + 1) % du.size
        stream = p.play(id, gain, gain, 1, 0, 1f + (Random.nextFloat() - 0.5f) * 0.1f)
        BtLog.i("SOUND du gain=$gain")
    }

    /** Placement feedback (frame dropped, aligned): the same wood, quieter. */
    fun tick() {
        val p = pool ?: return
        if (muted || loaded < 2) return
        p.play(du[1], gain * 0.5f, gain * 0.5f, 1, 0, 1.1f)
    }
}
