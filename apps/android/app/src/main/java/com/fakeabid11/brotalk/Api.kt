package com.fakeabid11.brotalk

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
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
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.coroutineScope

fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { put(it.first, it.second ?: JSONObject.NULL) } }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONObject.text(key: String) = optString(key).takeUnless { it == "null" } ?: ""
internal data class ApiSession(val value: JSONObject?, val versions: SessionVersions) {
    val revision: Long get() = versions.revision
    val loginGeneration: Long get() = versions.loginGeneration
}
internal class ApiRevision(val revision: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ApiRevision>
}
object Api {
    private lateinit var preferences: android.content.SharedPreferences
    private lateinit var appContext: Context
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private val mutex = Mutex()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var credentials = ApiSession(null, SessionVersions())
    val session: JSONObject? get() = credentials.value
    val sessionRevision: Long get() = credentials.revision
    internal fun sessionSnapshot(): ApiSession = credentials
    val me: String get() = session?.optJSONObject("user")?.text("id") ?: ""
    @Synchronized fun init(context: Context) {
        if (::preferences.isInitialized) return
        appContext = context.applicationContext
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        preferences = EncryptedSharedPreferences.create(context, "credentials", key, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        val versions = SessionVersions(preferences.getLong("revision", 0), preferences.getLong("login_generation", 0)).restarted()
        credentials = ApiSession(runCatching { preferences.getString("session", null)?.let(::JSONObject) }.getOrNull(), versions)
        preferences.edit().putLong("revision", versions.revision).putLong("login_generation", versions.loginGeneration).commit()
    }
    @Synchronized private fun save(value: JSONObject?, newLogin: Boolean = false) {
        val changed = newLogin || session?.optJSONObject("user")?.text("id") != value?.optJSONObject("user")?.text("id")
        val versions = if (changed) credentials.versions.loginChanged() else credentials.versions
        credentials = ApiSession(value, versions)
        val saved = preferences.edit().putString("session", value?.toString()).putLong("revision", versions.revision).putLong("login_generation", versions.loginGeneration)
        // Make account invalidation durable before a notification can reference it.
        if (changed) saved.commit() else saved.apply()
        if (changed) {
            CallRuntime.sessionChanged()
            CallAlerts.clear()
            clearMessageAlerts(appContext)
        }
    }
    @Synchronized private fun saveIfCurrent(value: JSONObject?, revision: Long) {
        if (sessionRevision != revision) throw CancellationException("Session changed")
        save(value)
    }
    @Synchronized private fun sessionFor(revision: Long): JSONObject? {
        if (sessionRevision != revision) throw CancellationException("Session changed")
        return session
    }
    private suspend fun execute(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call=http.newCall(request)
        continuation.invokeOnCancellation {call.cancel()}
        call.enqueue(object:Callback{
            override fun onFailure(call:Call,error:IOException){if(continuation.isActive)continuation.resumeWithException(error)}
            override fun onResponse(call:Call,response:Response){continuation.resume(response,onCancellation={_,value,_->value.close()})}
        })
    }
    private suspend fun raw(action: String, body: JSONObject, token: String? = null, revision: Long = sessionRevision): Any = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url("${BuildConfig.SUPABASE_URL}/functions/v1/api")
            .header("apikey", BuildConfig.SUPABASE_KEY)
            .post(obj("action" to action, "body" to body).toString().toRequestBody("application/json".toMediaType()))
        if (!token.isNullOrEmpty()) builder.header("Authorization", "Bearer $token")
        execute(builder.build()).use { response ->
            val text = response.body?.string() ?: throw IllegalStateException("Empty server response")
            if (!response.isSuccessful) { if(response.code==401)saveIfCurrent(null, revision);throw IllegalStateException(runCatching { JSONObject(text).text("error") }.getOrDefault("Connection failed")) }
            when { text.startsWith("[") -> JSONArray(text); text == "null" -> JSONObject.NULL; else -> JSONObject(text) }
        }
    }
    internal var requestOverride: (suspend (String, JSONObject, Long) -> Any)? = null
    internal var authOverride: (suspend (String, String, String, String) -> JSONObject)? = null
    internal fun setTestSession(value: JSONObject?) { check(BuildConfig.DEBUG); save(value, newLogin = true) }
    suspend fun call(action: String, body: JSONObject = JSONObject()): Any =
        callAt(currentCoroutineContext()[ApiRevision]?.revision ?: sessionRevision, action, body)
    suspend fun callAt(revision: Long, action: String, body: JSONObject = JSONObject()): Any {
        sessionFor(revision) ?: throw CancellationException("Session ended")
        requestOverride?.let { handler ->
            check(BuildConfig.DEBUG)
            val result = handler(action, body, revision)
            sessionFor(revision) ?: throw CancellationException("Session ended")
            return result
        }
        mutex.withLock {
            val saved = sessionFor(revision)
            if (saved != null && saved.optLong("expires_at") * 1000 < System.currentTimeMillis() + 60000) {
                val refreshed = raw("refresh", obj("refresh_token" to saved.text("refresh_token")), revision = revision) as JSONObject
                saveIfCurrent(refreshed.getJSONObject("session"), revision)
            }
        }
        val token = sessionFor(revision)?.text("access_token")
        val result=raw(action, body, token, revision)
        if (sessionRevision != revision) throw CancellationException("Session changed")
        if(action=="password")saveIfCurrent(null, revision)
        return result
    }
    suspend fun auth(action: String, username: String, password: String, code: String) {
        val revision = sessionRevision
        val result = authOverride?.let { check(BuildConfig.DEBUG); it(action, username, password, code) }
            ?: raw(action, obj("username" to username, "password" to password, "code" to code)) as JSONObject
        if (revision != sessionRevision) throw CancellationException("Session changed")
        result.optJSONObject("session")?.let {
            save(it, newLogin = true)
            PushRegistration.schedule(appContext)
        }
    }
    suspend fun logout() {
        val old = sessionSnapshot()
        val oldActor=old.value?.optJSONObject("user")?.text("id").orEmpty()
        val oldSession=CallSession(oldActor,old.revision)
        val ownedIds=CallRuntime.markers(appContext).all().filter {it.actor==oldActor}.map {it.id}
        val token = old.value?.text("access_token")
        val handler = requestOverride
        // Invalidate in-flight work before a slow or unreachable logout endpoint.
        save(null)
        cleanupScope.launch {
            suspend fun oldRequest(action: String, body: JSONObject): Any =
                if (BuildConfig.DEBUG && handler != null) handler(action,body,old.revision)
                else raw(action,body,token,old.revision)
            // Only this installation's persisted IDs may use the captured old credential.
            // Local invalidation above is immediate; no continuation can adopt a new login.
            withTimeoutOrNull(10_000) {
                coroutineScope {
                    ownedIds.forEach {id->launch {
                        runCatching {
                            boundedRetry(3,10_000,longArrayOf(1_000,3_000)) {
                                withTimeout(2_500){oldRequest("call_end",obj("id" to id))}
                            }
                            CallRuntime.clearMarker(appContext,oldSession,id)
                        }
                    }}
                }
            }
            withTimeoutOrNull(5_000){runCatching {if(handler!=null || !token.isNullOrEmpty())oldRequest("logout",JSONObject())}}
        }
    }
}
