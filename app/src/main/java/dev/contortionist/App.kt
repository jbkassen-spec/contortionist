package dev.contortionist

import android.app.Application
import dev.contortionist.nfc.StickerStore
import dev.contortionist.pc.PcLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    /** For work that must outlive a screen, such as a sticker's web request. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val pc by lazy { PcLink(this, scope) }
    val stickers by lazy { StickerStore(this) }
}
