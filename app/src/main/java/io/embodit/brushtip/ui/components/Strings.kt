package io.embodit.brushtip.ui.components

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import io.embodit.brushtip.platform.Lang
import java.util.Locale

/**
 * Copy for the language chosen in the app (follow system / 中文 / English), switched live: the screens provide a
 * Resources object for that locale and every panel reads its strings from it; the 3D plates use the same resources.
 */
val LocalBtResources = staticCompositionLocalOf<Resources> { error("LocalBtResources not provided") }

fun localizedResources(context: Context, lang: Lang): Resources {
    val tag =
        when (lang) {
            Lang.SYSTEM -> return context.resources
            Lang.ZH -> "zh-CN"
            Lang.EN -> "en"
        }
    val configuration = Configuration(context.resources.configuration)
    configuration.setLocale(Locale.forLanguageTag(tag))
    return context.createConfigurationContext(configuration).resources
}

@Composable
@ReadOnlyComposable
fun rs(@StringRes id: Int): String = LocalBtResources.current.getString(id)

@Composable
@ReadOnlyComposable
fun rs(@StringRes id: Int, vararg args: Any): String = LocalBtResources.current.getString(id, *args)

/** True when the copy shown is Chinese (stroke names come from the domain in both languages). */
@Composable
@ReadOnlyComposable
fun zhUi(): Boolean = LocalBtResources.current.configuration.locales.get(0)?.language == "zh"

/** Sizes, dp (design `windowModel`): one Planar window 560 x 480; the stroke plate 360 x 120 and the hint plate 360 x 72 at 0.5 mm / dp. */
object PanelSizes {
    const val WINDOW_W = 560f
    const val WINDOW_H = 480f
    const val STROKE_W = 360f
    const val STROKE_H = 120f
    const val HINT_W = 360f
    /** The Watch plate (v0.2): five keys in its second row. */
    const val WATCH_W = 560f
    const val HINT_H = 72f
    /** Physical size of a plate dp (design: 360 dp = 0.18 m). */
    const val PLATE_M_PER_DP = 0.0005f
}
