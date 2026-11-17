package io.embodit.brushtip.ui.theme

import androidx.compose.ui.graphics.Color

/** The design's colours (design-package `palette`). The only file with colour literals. */
object BtColors {
    // palette.colorScheme overrides
    val Accent = Color(0xFFC8362B) // design-style: fixed-figma-color 朱砂 current stroke, demo-cell marks, main button
    val OnAccent = Color(0xFFFFFFFF) // design-style: fixed-figma-color ink on the main button (5.2:1)
    val Success = Color(0xFF3C9A6E) // design-style: fixed-figma-color 玉绿 placed corners, practised dots
    val Warning = Color(0xFFE0A030) // design-style: fixed-figma-color 琥珀 corner to drag, practice-cell marks
    val Error = Color(0xFFD9534A) // design-style: fixed-figma-color quit / clear

    // keys and bars (opaque fills: readable on any glass, sun-patch QA q1-1 / q1-2)
    val KeyFill = Color(0xFF3B3A36) // design-style: fixed-figma-color plain key on the glass (white ink 11:1)
    val KeyInk = Color(0xFFFFFFFF) // design-style: fixed-figma-color plain key ink
    val KeyFillLight = Color(0xFFEDE6D6) // design-style: fixed-figma-color plain key on the dark plate (OnFill ink 13:1)
    val OnFill = Color(0xFF1F1B16) // design-style: fixed-figma-color ink on light fills (amber, paper, light keys)
    val DangerKey = Color(0xFFF08A80) // design-style: fixed-figma-color danger key fill (OnFill ink 7.6:1)
    val BarBg = Color(0xFF2A2824) // design-style: fixed-figma-color inline bar background
    val BarInk = Color(0xFFF3EAD3) // design-style: fixed-figma-color inline bar text (13:1)
    val SelectedRow = Color(0xFFF3EAD3) // design-style: fixed-figma-color selected copybook row (paper colour)
    val CardFill = Color(0xFF34322D) // design-style: fixed-figma-color char cells / cards on the glass
    val CardInk = Color(0xFFF3EAD3) // design-style: fixed-figma-color glyphs and text on cards (11.6:1)
    val CardInkDim = Color(0xFFCFC6B0) // design-style: fixed-figma-color secondary text on cards (8.4:1)

    // named tokens (palette.namedTokens)
    val Ink = Color(0xFF1B1B1F) // design-style: fixed-figma-color ink
    val Paper = Color(0xFFF3EAD3) // design-style: fixed-figma-color virtual rice paper
    val Bamboo = Color(0xFFB98A52) // design-style: fixed-figma-color virtual desk / shaft
    val PlateInk = Color(0xFF23221F) // design-style: fixed-figma-color stroke plate background
    val PlateText = Color(0xFFF3EAD3) // design-style: fixed-figma-color stroke plate text (14:1)
    val GridLine = Color(0xFF8A7F6A) // design-style: fixed-figma-color 米字格 lines (60 %)
    val TipInk = Color(0xFF2A2A30) // design-style: fixed-figma-color dipped brush tip
    val Hair = Color(0xFFEFE8DA) // design-style: fixed-figma-color 羊毫 tip colour
    val Ferrule = Color(0xFF6E5235) // design-style: fixed-figma-color 笔斗
    val Cord = Color(0xFFB5332A) // design-style: fixed-figma-color 挂绳
    val Node = Color(0xFF8E6638) // design-style: fixed-figma-color bamboo node
    val DeskWood = Color(0xFFC9A877) // design-style: fixed-figma-color virtual desk top (浅木色)
    val DeskEdge = Color(0xFF6E5235) // design-style: fixed-figma-color virtual desk edge line
    val FrameLine = Color(0xFFFFFFFF) // design-style: fixed-figma-color paper frame line while aligning
    val CornerOk = Color(0xFF3C9A6E) // design-style: fixed-figma-color placed corner
    val CornerNow = Color(0xFFE0A030) // design-style: fixed-figma-color corner to drag
    val CornerTodo = Color(0xFFFFFFFF) // design-style: fixed-figma-color corners not placed yet
    val Bad = Color(0xFFF07A6A) // design-style: fixed-figma-color 珊瑚红 "not a desk" cross
}
