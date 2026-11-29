package app.wattlo

/** Shared colours (ARGB) for the watch and phone UIs. */
object Palette {
    const val GREEN = 0xFF4ADE80.toInt()
    const val GREEN_DIM = 0xFF1C4A2C.toInt()
    const val RED = 0xFFFF5A5F.toInt()
    const val RED_DIM = 0xFF5A2224.toInt()
    /** Time without power that is already over, as text: red, but quieter than the live one. */
    const val RED_MUTED = 0xFFB34A4E.toInt()
    const val NODATA = 0xFF3A3F47.toInt()
    const val NODATA_DIM = 0xFF22262B.toInt()
    const val GREY = 0xFFC9CDD3.toInt()
    const val LABEL = 0xFF7D838C.toInt()
    const val AMBER = 0xFFFFC14D.toInt()
    const val AMBER_DIM = 0xFF5A4520.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BG = 0xFF000000.toInt()
    const val CARD = 0xFF1C1F24.toInt()

    /** Tomorrow: the border and the day mark of its capsule, and the light tone of its labels. */
    const val TOMORROW = 0xFF60A5FA.toInt()
    const val TOMORROW_LIGHT = 0xFF93C5FD.toInt()
}
