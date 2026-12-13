package com.fakeabid11.brotalk

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One device preference shared by Settings, the call screen and the foreground service. */
internal class AudioPreferences(context: Context) {
    private val storage = context.getSharedPreferences("brotalk_audio", Context.MODE_PRIVATE)
    private val noiseEnabled = MutableStateFlow(storage.getBoolean("noise_suppression", true))
    val noiseSuppression = noiseEnabled.asStateFlow()

    fun setNoiseSuppression(enabled: Boolean) {
        storage.edit().putBoolean("noise_suppression", enabled).apply()
        noiseEnabled.value = enabled
    }
}

internal val Context.audioPreferences: AudioPreferences
    get() = (applicationContext as BroTalkApplication).audioPreferences
