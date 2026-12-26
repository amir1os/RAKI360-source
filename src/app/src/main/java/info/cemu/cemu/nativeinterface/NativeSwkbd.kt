package info.cemu.cemu.nativeinterface

import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep

// Adapted from Cemu for Android (MPL-2.0). The native core calls makeVisible()/hide().
object NativeSwkbd {
    object SwkbdState {
        data class State(
            val text: String,
            val maxLength: Int,
        )

        private val BlacklistedCharactersRegex =
            Regex("[^\\da-zA-Z \\-/;:',.?!#\\[\\]$%^&*()_@\\\\<>+=]")

        @Volatile
        var listener: ((State?) -> Unit)? = null

        private val main = Handler(Looper.getMainLooper())

        @Volatile
        private var maxLength: Int = 0

        fun updateText(text: String) {
            val numChars = if (maxLength > 0) maxLength else text.length
            val newText = BlacklistedCharactersRegex.replace(text, "").take(numChars)
            onTextChanged(newText)
        }

        @Keep
        @JvmStatic
        @Suppress("unused")
        private fun makeVisible(initialText: String?, max: Int) {
            maxLength = max
            val state = State(initialText ?: "", max)
            main.post { listener?.invoke(state) }
        }

        @Keep
        @JvmStatic
        @Suppress("unused")
        private fun hide() {
            main.post { listener?.invoke(null) }
        }
    }

    @JvmStatic
    external fun initializeSwkbd()

    @JvmStatic
    private external fun onTextChanged(text: String?)

    @JvmStatic
    external fun onFinishedInputEdit()
}
