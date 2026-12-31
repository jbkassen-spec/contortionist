package dev.contortionist

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import dev.contortionist.nfc.StepRunner
import dev.contortionist.nfc.Sticker

/** Opened by Android when the phone touches one of our stickers. It has no screen of its own. */
class StickerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val sticker = (application as App).stickers.find(Sticker.idFrom(intent?.dataString))
            if (sticker == null) Toast.makeText(this, "This sticker is not set up on this phone", Toast.LENGTH_SHORT).show()
            else StepRunner(this).run(sticker)
        }
        finish()
    }
}
