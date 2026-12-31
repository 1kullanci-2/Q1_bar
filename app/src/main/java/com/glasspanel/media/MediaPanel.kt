package com.glasspanel.media

/** Kilit ekranı panelinin ortak yüzü: iki kartlı panel ve tam ekran panel aynı şekilde kullanılır. */
interface MediaPanel {
    /** Kapak değişince vurgu rengini bildirir. */
    var onPalette: ((Int) -> Unit)?

    /** Uygulama simgesine/kutucuğuna dokunulunca çağrılır. */
    var onOpenApp: (() -> Unit)?

    /** Panel kapatılmak istenince çağrılır (tam ekran panelde yukarıdaki çubuk aşağı çekilince). */
    var onClose: (() -> Unit)?

    fun render()
}
