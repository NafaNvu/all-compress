package nafa.nekolabs.compressbkp

import android.widget.VideoView

/** Preview video hanya 3 detik pertama, diulang terus. */
fun VideoView.loopFirstSeconds(seconds: Int = 3) {
    val view = this
    val tick = object : Runnable {
        override fun run() {
            if (!view.isAttachedToWindow) return
            if (view.currentPosition >= seconds * 1000) view.seekTo(0)
            view.postDelayed(this, 100)
        }
    }
    setOnPreparedListener {
        start()
        view.removeCallbacks(tick)
        view.post(tick)
    }
    setOnCompletionListener {
        seekTo(0)
        start()
    }
}
