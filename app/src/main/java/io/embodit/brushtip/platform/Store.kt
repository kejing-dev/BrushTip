package io.embodit.brushtip.platform

import android.content.Context
import io.embodit.brushtip.domain.CellGrid
import io.embodit.brushtip.domain.Hand
import io.embodit.brushtip.domain.Speed
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

enum class Lang { SYSTEM, ZH, EN }

enum class Volume(val gain: Float) { LOW(0.6f), MID(0.8f), HIGH(1f) }

/** How a forward key fires (design `input.penGrip`): pinch released on the key, or a 0.8 s dwell. */
enum class Advance { PINCH, DWELL }

/** Device settings (design `dataModel.settings`). */
data class Prefs(
    val hand: Hand = Hand.RIGHT,
    val lang: Lang = Lang.SYSTEM,
    val cellMm: Float = CellGrid.DEFAULT_CELL_MM,
    val speed: Speed = Speed.NORMAL,
    val traceOutline: Boolean = true,
    val autoPlay: Boolean = false,
    val brushOpacity: Int = 65,
    val advance: Advance = Advance.PINCH,
    val muted: Boolean = false,
    val volume: Volume = Volume.LOW,
    val deskHeightCm: Int = 72,
    val deskYawDeg: Float = 0f,
    val school: String = "yan",
    /** How items open: "WATCH" (the brush writes by itself, default) or "WRITE" (write along), the one used last. */
    val mode: String = "WATCH",
    /** The name on the user's seal (v0.3.1), "" = not signed yet: the sheets carry 「永」. */
    val sealName: String = "",
)

data class ItemProgress(val watched: Boolean = false, val practiced: Boolean = false)

/** Progress (design `dataModel.progress`): per item, not per school (design `schools.progressRule`). */
data class Progress(
    val items: Map<String, ItemProgress> = emptyMap(),
    val lastItem: String? = null,
    val lastStroke: Int = 0,
    val practiceCell: Int = 0,
    val recent: List<String> = emptyList(),
) {
    fun of(id: String): ItemProgress = items[id] ?: ItemProgress()

    fun with(id: String, f: (ItemProgress) -> ItemProgress): Progress = copy(items = items + (id to f(of(id))))
}

/** The saved paper frame (design `dataModel.frame`): an anchor at the sheet centre + the frame relative to it. */
data class FrameRec(
    val anchorId: String?,
    /** Paper centre and away-heading in anchor space; also the Stage pose when the anchor is missing. */
    val cx: Float, val cy: Float, val cz: Float, val yaw: Float,
    val anchorPos: FloatArray?, val anchorRot: FloatArray?,
    val widthMm: Float, val heightMm: Float, val liftMm: Float, val savedAt: Long,
)

/** SharedPreferences for [Prefs]; files/progress.json and files/frame.json (design `dataModel.storage`). */
class Store(context: Context) {
    private val p = context.getSharedPreferences("brush_tip", Context.MODE_PRIVATE)
    private val progressFile = File(context.filesDir, "progress.json")
    private val frameFile = File(context.filesDir, "frame.json")

    fun prefs(): Prefs {
        val d = Prefs()
        fun <T : Enum<T>> en(key: String, def: T, values: Array<T>): T = values.firstOrNull { it.name == p.getString(key, def.name) } ?: def
        return Prefs(
            hand = en("hand", d.hand, Hand.values()),
            lang = en("lang", d.lang, Lang.values()),
            cellMm = p.getFloat("cellMm", d.cellMm),
            speed = en("speed", d.speed, Speed.values()),
            traceOutline = p.getBoolean("traceOutline", d.traceOutline),
            autoPlay = p.getBoolean("autoPlay", d.autoPlay),
            brushOpacity = p.getInt("brushOpacity", d.brushOpacity),
            advance = en("advance", d.advance, Advance.values()),
            muted = p.getBoolean("muted", d.muted),
            volume = en("volume", d.volume, Volume.values()),
            deskHeightCm = p.getInt("deskHeightCm", d.deskHeightCm),
            deskYawDeg = p.getFloat("deskYawDeg", d.deskYawDeg),
            school = p.getString("school", d.school) ?: d.school,
            mode = p.getString("mode", d.mode) ?: d.mode,
            sealName = p.getString("sealName", d.sealName) ?: d.sealName,
        )
    }

    fun savePrefs(v: Prefs) {
        p.edit()
            .putString("hand", v.hand.name).putString("lang", v.lang.name).putFloat("cellMm", v.cellMm).putString("speed", v.speed.name)
            .putBoolean("traceOutline", v.traceOutline).putBoolean("autoPlay", v.autoPlay).putInt("brushOpacity", v.brushOpacity)
            .putString("advance", v.advance.name).putBoolean("muted", v.muted).putString("volume", v.volume.name)
            .putInt("deskHeightCm", v.deskHeightCm).putFloat("deskYawDeg", v.deskYawDeg).putString("school", v.school)
            .putString("mode", v.mode).putString("sealName", v.sealName)
            .apply()
    }

    fun progress(): Progress = runCatching { if (progressFile.exists()) decodeProgress(progressFile.readText()) else Progress() }.onFailure { BtLog.w("SAVE progress load failed: $it") }.getOrDefault(Progress())

    fun saveProgress(v: Progress) = write(progressFile, encodeProgress(v))

    fun frame(): FrameRec? = runCatching { if (frameFile.exists()) decodeFrame(frameFile.readText()) else null }.onFailure { BtLog.w("SAVE frame load failed: $it") }.getOrNull()

    fun saveFrame(v: FrameRec?) {
        if (v == null) {
            frameFile.delete()
            return
        }
        write(frameFile, encodeFrame(v))
    }

    private fun write(f: File, text: String) {
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) {
                f.writeText(text)
                tmp.delete()
            }
        }.onFailure { BtLog.w("SAVE ${f.name} failed: $it") }
    }

    companion object {
        fun encodeProgress(v: Progress): String {
            val o = JSONObject()
            val items = JSONObject()
            v.items.forEach { (k, ip) -> items.put(k, JSONObject().put("w", ip.watched).put("p", ip.practiced)) }
            o.put("items", items)
            o.put("lastItem", v.lastItem ?: "")
            o.put("lastStroke", v.lastStroke)
            o.put("practiceCell", v.practiceCell)
            o.put("recent", JSONArray(v.recent))
            return o.toString()
        }

        fun decodeProgress(text: String): Progress {
            val o = JSONObject(text)
            val items = HashMap<String, ItemProgress>()
            o.optJSONObject("items")?.let { io -> io.keys().forEach { k -> val e = io.getJSONObject(k); items[k] = ItemProgress(e.optBoolean("w"), e.optBoolean("p")) } }
            val r = o.optJSONArray("recent") ?: JSONArray()
            return Progress(items, o.optString("lastItem").ifEmpty { null }, o.optInt("lastStroke"), o.optInt("practiceCell"), (0 until r.length()).map { r.getString(it) })
        }

        private fun arr(a: FloatArray?) = if (a == null) JSONArray() else JSONArray().apply { a.forEach { put(it.toDouble()) } }

        private fun arr(a: JSONArray?): FloatArray? = if (a == null || a.length() == 0) null else FloatArray(a.length()) { a.getDouble(it).toFloat() }

        fun encodeFrame(v: FrameRec): String =
            JSONObject()
                .put("version", 1).put("anchorId", v.anchorId ?: "").put("c", JSONArray().put(v.cx.toDouble()).put(v.cy.toDouble()).put(v.cz.toDouble()))
                .put("yaw", v.yaw.toDouble()).put("anchorPos", arr(v.anchorPos)).put("anchorRot", arr(v.anchorRot))
                .put("w", v.widthMm.toDouble()).put("h", v.heightMm.toDouble()).put("lift", v.liftMm.toDouble()).put("savedAt", v.savedAt)
                .toString()

        fun decodeFrame(text: String): FrameRec {
            val o = JSONObject(text)
            val c = o.getJSONArray("c")
            return FrameRec(
                o.optString("anchorId").ifEmpty { null }, c.getDouble(0).toFloat(), c.getDouble(1).toFloat(), c.getDouble(2).toFloat(), o.getDouble("yaw").toFloat(),
                arr(o.optJSONArray("anchorPos")), arr(o.optJSONArray("anchorRot")),
                o.getDouble("w").toFloat(), o.getDouble("h").toFloat(), o.optDouble("lift", 0.0).toFloat(), o.optLong("savedAt"),
            )
        }
    }
}
