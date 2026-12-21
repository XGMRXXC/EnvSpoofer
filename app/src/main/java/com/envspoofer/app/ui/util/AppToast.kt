package com.envspoofer.app.ui.util

import android.content.Context
import android.widget.Toast
import com.envspoofer.app.data.ConfigRepository

/** Toast helper that applies the selected app language to hard-coded Chinese messages. */
object AppToast {
    fun makeText(context: Context, text: CharSequence, duration: Int): Toast {
        val translated = AppLanguage.translate(
            text.toString(),
            ConfigRepository.appLanguage.value,
        )
        return Toast.makeText(context, translated, duration)
    }
}
