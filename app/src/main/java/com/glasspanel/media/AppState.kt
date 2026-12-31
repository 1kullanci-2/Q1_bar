package com.glasspanel.media

import android.content.Context
import android.content.Intent

/** Uygulamayı komple aç / kapat: kapalıyken arka plan bildirimi kalkar, panel ve widget çalışmaz. */
object AppState {

    fun setEnabled(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        Prefs.setEnabled(app, on)
        if (on) {
            KeepAliveService.start(app)
            KeepAliveService.rebind(app)
        } else {
            app.stopService(Intent(app, KeepAliveService::class.java))
        }
        MediaListenerService.instance?.reload()
        MediaWidgetProvider.refresh(app)
    }
}
