package com.fakeabid11.brotalk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

internal object CallPermissions {
    fun required(kind: String): Array<String> =
        if (kind == "video") arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        else arrayOf(Manifest.permission.RECORD_AUDIO)

    fun missingReason(context: Context, kind: String): String? =
        when (required(kind).firstOrNull { !granted(context, it) }) {
            null -> null
            Manifest.permission.RECORD_AUDIO -> "Microphone permission is required for calls"
            else -> "Camera permission is required for video calls"
        }

    /** Instrumentation can deny an already granted permission without killing its own process. */
    internal var override: ((String) -> Boolean)? = null
    fun granted(context: Context, permission: String): Boolean =
        if (BuildConfig.DEBUG && override != null) override!!.invoke(permission)
        else ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
