package com.fakeabid11.brotalk

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

internal object CallPermissions {
    /** Instrumentation can deny an already granted permission without killing its own process. */
    internal var override: ((String) -> Boolean)? = null
    fun granted(context: Context, permission: String): Boolean =
        if (BuildConfig.DEBUG && override != null) override!!.invoke(permission)
        else ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
