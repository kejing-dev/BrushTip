package io.embodit.brushtip.ui.window

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.TabBar
import com.pico.spatial.ui.platform.ViewPoint
import io.embodit.brushtip.platform.BtLog
import io.embodit.brushtip.ui.components.glassRefresh

/*
 * 主窗口模板（taste D8「合成一个窗口模板」+ D21 拖动交给系统 + D26 设置里退出应用），产线 prompts/snippets/
 * MainWindowTemplate.kt 的本应用版。差别：
 *  - 当前页由应用的状态机决定，调试广播和面板按钮走同一套事件；
 *  - 页签只在三张主页出现（设计 tabBarRule / M6、needsCheck N11）：[tabs] 为 null 时不组合 TabBar，系统的页签小窗随之消失；
 *  - 页签文字由应用传进来（中英双语，TabBar 文案走字符串资源）。
 * 规矩照旧：应用全部 2D 内容都在这一个系统窗口里；页面用系统 TabBar 切（系统挂在窗口左侧的独立小窗）；拖动 / 关闭 /
 * 最小化是系统窗口控件（窗口下方的小圆点），这里不写任何拖动代码。
 */

/** One TabBar entry. [icon]: a Material Symbols vector (taste D23). */
class TabItem(val id: String, val label: String, @DrawableRes val icon: Int)

/** The app's single main window: [content] fills it; [tabs] (null = none on this page) sits on its left edge. */
@Composable
fun MainWindow(tabs: List<TabItem>?, current: String?, onSelect: (String) -> Unit, content: @Composable () -> Unit) {
    // glassRefresh: the emulator's first window frame can come up with a black lower half (factory notes)
    Box(Modifier.fillMaxSize().then(glassRefresh()).padding(horizontal = 24.dp, vertical = 16.dp)) { content() }
    if (tabs != null) {
        TabBar(followViewpoints = setOf(ViewPoint.Front, ViewPoint.Left)) {
            tabs.forEach { t ->
                item(
                    selected = current == t.id,
                    onClick = { BtLog.i("TAB ${t.id}"); onSelect(t.id) },
                    mainContent = { Icon(painter = painterResource(t.icon), contentDescription = t.label) },
                    supportContent = { Text(t.label) },
                )
            }
        }
    }
}
