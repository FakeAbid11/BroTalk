package com.fakeabid11.brotalk

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.io.IOException
import kotlin.coroutines.resumeWithException

fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { put(it.first, it.second ?: JSONObject.NULL) } }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONObject.text(key: String) = optString(key).takeUnless { it == "null" } ?: ""
object Api {
    private lateinit var preferences: android.content.SharedPreferences
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private val mutex = Mutex()
    @Volatile var session: JSONObject? = null
        private set
    val me: String get() = session?.optJSONObject("user")?.text("id") ?: ""
    fun init(context: Context) {
        if (::preferences.isInitialized) return
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        preferences = EncryptedSharedPreferences.create(context, "credentials", key, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        session = runCatching { preferences.getString("session", null)?.let(::JSONObject) }.getOrNull()
    }
    private fun save(value: JSONObject?) { session = value; preferences.edit().putString("session", value?.toString()).apply() }
    private suspend fun execute(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call=http.newCall(request)
        continuation.invokeOnCancellation {call.cancel()}
        call.enqueue(object:Callback{
            override fun onFailure(call:Call,error:IOException){if(continuation.isActive)continuation.resumeWithException(error)}
            override fun onResponse(call:Call,response:Response){continuation.resume(response,onCancellation={_,value,_->value.close()})}
        })
    }
    private suspend fun raw(action: String, body: JSONObject, token: String? = null): Any = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url("${BuildConfig.SUPABASE_URL}/functions/v1/api")
            .header("apikey", BuildConfig.SUPABASE_KEY)
            .post(obj("action" to action, "body" to body).toString().toRequestBody("application/json".toMediaType()))
        if (!token.isNullOrEmpty()) builder.header("Authorization", "Bearer $token")
        execute(builder.build()).use { response ->
            val text = response.body?.string() ?: throw IllegalStateException("Empty server response")
            if (!response.isSuccessful) { if(response.code==401)save(null);throw IllegalStateException(runCatching { JSONObject(text).text("error") }.getOrDefault("Connection failed")) }
            when { text.startsWith("[") -> JSONArray(text); text == "null" -> JSONObject.NULL; else -> JSONObject(text) }
        }
    }
    suspend fun call(action: String, body: JSONObject = JSONObject()): Any {
        mutex.withLock {
            val saved = session
            if (saved != null && saved.optLong("expires_at") * 1000 < System.currentTimeMillis() + 60000) {
                val refreshed = raw("refresh", obj("refresh_token" to saved.text("refresh_token"))) as JSONObject
                save(refreshed.getJSONObject("session"))
            }
        }
        val result=raw(action, body, session?.text("access_token"))
        if(action=="password")save(null)
        return result
    }
    suspend fun auth(action: String, username: String, password: String, code: String) {
        val result = raw(action, obj("username" to username, "password" to password, "code" to code)) as JSONObject
        result.optJSONObject("session")?.let(::save)
    }
    suspend fun logout() { runCatching { call("logout") }; save(null) }
}
