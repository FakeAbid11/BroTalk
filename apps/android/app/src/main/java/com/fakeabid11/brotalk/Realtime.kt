package com.fakeabid11.brotalk

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object Realtime {
    private val client=OkHttpClient.Builder().pingInterval(25,TimeUnit.SECONDS).build()
    fun events(): Flow<Unit> = callbackFlow {
        var sequence=1
        val topic="realtime:brotalk-${Api.me}"
        val ws=client.newWebSocket(Request.Builder().url("${BuildConfig.SUPABASE_URL.replace("https://","wss://")}/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_KEY}&vsn=1.0.0").build(),object:WebSocketListener(){
            override fun onOpen(webSocket:WebSocket,response:Response){
                webSocket.send(obj("topic" to topic,"event" to "phx_join","ref" to "1","payload" to obj("access_token" to Api.session?.text("access_token"),"config" to obj("postgres_changes" to JSONArray().put(obj("event" to "*","schema" to "public"))))).toString())
                trySend(Unit)
            }
            override fun onMessage(webSocket:WebSocket,text:String){
                runCatching {val message=JSONObject(text);if(message.text("event")=="postgres_changes")trySend(Unit)}
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){close(t)}
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String){close()}
        })
        val heartbeat=launch {while(isActive){delay(25000);ws.send(obj("topic" to "phoenix","event" to "heartbeat","ref" to (++sequence).toString(),"payload" to JSONObject()).toString());ws.send(obj("topic" to topic,"event" to "access_token","ref" to (++sequence).toString(),"payload" to obj("access_token" to Api.session?.text("access_token"))).toString())}}
        awaitClose {heartbeat.cancel();ws.close(1000,"App backgrounded")}
    }.retryWhen {_,_->delay(4000);true}
}
