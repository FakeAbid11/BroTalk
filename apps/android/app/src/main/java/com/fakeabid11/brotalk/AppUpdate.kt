package com.fakeabid11.brotalk

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val UPDATE_PART_SIZE = 5 * 1024 * 1024
private const val MAX_UPDATE_SIZE = 128 * 1024 * 1024

internal data class AppUpdate(val version: String, val sha256: String, val size: Int) {
    fun apk(context: Context) = File(context.cacheDir, "updates/$sha256.apk")
}

internal data class UpdateDownload(val update: AppUpdate, val parts: List<HttpUrl>)

private fun versionNumber(version: String): Long {
    val parts = version.split('.')
    require(parts.size == 3)
    return parts.fold(0L) { value, part ->
        require(part.matches(Regex("0|[1-9][0-9]{0,5}")))
        value * 1_000_000 + part.toLong()
    }
}

internal fun parseUpdate(data: JSONObject, current: String, service: String): UpdateDownload? {
    if (!(data.get("available") as Boolean)) return null
    val version = data.get("version") as String
    if (versionNumber(version) <= versionNumber(current)) return null
    val hash = data.get("sha256") as String
    require(hash.matches(Regex("[0-9a-f]{64}")))
    val rawSize = data.get("size")
    require(rawSize is Int || rawSize is Long)
    val bytes = (rawSize as Number).toLong()
    require(bytes in 1L..MAX_UPDATE_SIZE.toLong())
    val size = bytes.toInt()
    val array = data.getJSONArray("urls")
    require(array.length() == (size + UPDATE_PART_SIZE - 1) / UPDATE_PART_SIZE)
    val base = service.toHttpUrl()
    require(base.isHttps)
    val urls = List(array.length()) { index ->
        val url = (array.get(index) as String).toHttpUrl()
        require(url.isHttps && url.host == base.host && url.port == base.port)
        require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
        require(url.encodedPath == "/storage/v1/object/sign/brotalk-updates/$version/android/$hash/$index")
        require(!url.queryParameter("token").isNullOrBlank())
        url
    }
    return UpdateDownload(AppUpdate(version, hash, size), urls)
}

@Suppress("DEPRECATION")
private fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28)
    signingInfo?.apkContentsSigners?.toSet().orEmpty()
else signatures?.toSet().orEmpty()

internal suspend fun AppUpdate.checkFile(file: File) {
    check(file.length() == size.toLong())
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    check(digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } == sha256)
}

// Check the complete APK again just before handing its temporary read grant to Android.
@Suppress("DEPRECATION")
internal suspend fun AppUpdate.verify(context: Context, file: File = apk(context)) = withContext(Dispatchers.IO) {
    checkFile(file)
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val archive = checkNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
    check(archive.packageName == context.packageName && archive.versionName == version)
    check(PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed))
    val expected = installed.signers()
    check(expected.isNotEmpty() && expected == archive.signers())
}

private val updateHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS).build()
}
private val downloadLock = Mutex()

internal suspend fun clearUpdateCache(context: Context) = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        File(context.cacheDir, "updates").listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
}

internal suspend fun UpdateDownload.download(context: Context, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
    downloadLock.withLock {
        val target = update.apk(context)
        val directory = checkNotNull(target.parentFile)
        check(directory.isDirectory || directory.mkdirs())
        directory.listFiles()?.filter { it != target && it.isFile }?.forEach { it.delete() }
        if (target.exists()) {
            try {
                update.verify(context)
                return@withLock
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                check(target.delete())
            }
        }
        val temp = File.createTempFile("download-", ".apk", directory)
        try {
            temp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0
                for (url in parts) {
                    currentCoroutineContext().ensureActive()
                    var remaining = minOf(UPDATE_PART_SIZE, update.size - total)
                    val request = Request.Builder().url(url).build()
                    updateHttp.newCall(request).execute().use { response ->
                        check(response.code == 200)
                        val stream = checkNotNull(response.body).byteStream()
                        while (remaining > 0) {
                            currentCoroutineContext().ensureActive()
                            val count = stream.read(buffer, 0, minOf(buffer.size, remaining))
                            check(count > 0)
                            output.write(buffer, 0, count)
                            remaining -= count
                            total += count
                        }
                        check(stream.read() == -1)
                    }
                    progress((100L * total / update.size).toInt())
                }
                check(total == update.size)
            }
            update.verify(context, temp)
            check(temp.renameTo(target))
        } finally {
            temp.delete()
        }
    }
}
