package com.fakeabid11.brotalk

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.messaging.FirebaseMessaging
import io.livekit.android.renderer.SurfaceViewRenderer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val Background=Color(0xff24262b)
private val Panel=Color(0xff202227)
private val Accent=Color(0xff8492ee)
class MainActivity : ComponentActivity() {
    var deepPeer by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState);deepPeer=intent.getStringExtra("peer");setContent { MaterialTheme(colorScheme=darkColorScheme(primary=Accent,background=Background,surface=Panel,surfaceVariant=Color(0xff343740))) { Surface(Modifier.fillMaxSize()) { BroTalk(this) } } } }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent);setIntent(intent);deepPeer=intent.getStringExtra("peer") }
}
@Composable private fun Avatar(name: String,size:Int=42){Box(Modifier.size(size.dp).background(Color.hsl(((name.sumOf { it.code }*13)%360).toFloat(),.2f,.34f),RoundedCornerShape((size*.32f).dp)),contentAlignment=Alignment.Center){Text(name.take(2).uppercase(),fontWeight=FontWeight.SemiBold,fontSize=(size*.32).sp)}}
@Composable private fun ActionIcon(label:String,icon:ImageVector,action:()->Unit){IconButton(onClick=action){Icon(icon,label)}}
@Composable private fun AuthScreen(onLogin:()->Unit,onError:(String)->Unit){
    var mode by remember { mutableStateOf("login") };var username by remember {mutableStateOf("")};var password by remember {mutableStateOf("")};var code by remember {mutableStateOf("")};var busy by remember {mutableStateOf(false)};val scope=rememberCoroutineScope()
    Column(Modifier.fillMaxSize().imePadding().padding(28.dp),verticalArrangement=Arrangement.Center){
        Icon(Icons.Default.ChatBubbleOutline,null,tint=Accent,modifier=Modifier.size(46.dp));Spacer(Modifier.height(22.dp));Text("BroTalk",fontSize=34.sp,fontWeight=FontWeight.Bold)
        Text(if(mode=="login")"Your people. One conversation away." else "Private by invitation.",color=Color(0xffa9adb8));Spacer(Modifier.height(28.dp))
        Text(if(mode=="login")"Welcome back" else if(mode=="register")"Join your friends" else if(mode=="bootstrap")"Set up owner account" else "Reset password",fontSize=22.sp,fontWeight=FontWeight.SemiBold)
        OutlinedTextField(username,{username=it.take(24)},label={Text("Username")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=18.dp))
        OutlinedTextField(password,{password=it.take(128)},label={Text(if(mode=="reset")"New password" else "Password")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth().padding(top=12.dp))
        if(mode!="login")OutlinedTextField(code,{code=it},label={Text(if(mode=="register")"Invitation code" else if(mode=="bootstrap")"Owner setup code" else "Reset code")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=12.dp))
        Button(onClick={busy=true;scope.launch {runCatching {Api.auth(mode,username,password,code)}.onSuccess {if(mode=="reset"){mode="login";onError("Password reset. Log in now.")}else onLogin()}.onFailure {onError(it.message ?: "Could not sign in")};busy=false}},enabled=!busy&&username.isNotBlank()&&password.isNotEmpty(),modifier=Modifier.fillMaxWidth().padding(top=22.dp)){Text(if(busy)"Please wait…" else if(mode=="login")"Log in" else if(mode=="register")"Create account" else "Continue")}
        TextButton(onClick={mode=if(mode=="login")"register" else "login"}){Text(if(mode=="login")"Have an invitation? Create account" else "Back to log in")}
        if(mode=="login")Row {TextButton(onClick={mode="reset"}){Text("Forgot password?")};TextButton(onClick={mode="bootstrap";username="FakeAbid"}){Text("Owner setup")}}
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun BroTalk(activity: MainActivity){
    var signedIn by remember {mutableStateOf(Api.session!=null)};var snapshot by remember {mutableStateOf<JSONObject?>(null)};var peer by remember {mutableStateOf<String?>(null)};var messages by remember {mutableStateOf<List<JSONObject>>(emptyList())};var draft by remember {mutableStateOf("")};var modal by remember {mutableStateOf("")};var error by remember {mutableStateOf("")};var search by remember {mutableStateOf("")};var lookup by remember {mutableStateOf<JSONObject?>(null)};var generated by remember {mutableStateOf("")};var users by remember {mutableStateOf<List<JSONObject>>(emptyList())};var invites by remember {mutableStateOf<List<JSONObject>>(emptyList())};var pending by remember {mutableStateOf(false)};var more by remember {mutableStateOf(true)}
    val scope=rememberCoroutineScope();val clipboard=LocalClipboardManager.current;val context=LocalContext.current;val snackbar=remember {SnackbarHostState()};val latestPeer by rememberUpdatedState(peer);val refreshMutex=remember{Mutex()};var lastRead by remember{mutableStateOf("")}
    fun syncSession(){if(Api.session==null){CallEngine.current?.stop();signedIn=false;snapshot=null;peer=null;messages=emptyList();draft="";modal="";generated="";users=emptyList();invites=emptyList()}}
    suspend fun refresh(){refreshMutex.withLock{val data=Api.call("snapshot") as JSONObject;if(Api.session==null)return@withLock;snapshot=data;latestPeer?.let { selected->val incoming=(Api.call("messages",obj("peer" to selected)) as JSONArray).objects();if(latestPeer==selected&&Api.session!=null){messages=(messages+incoming).associateBy {it.text("id")}.values.sortedWith(compareBy({it.text("created_at")},{it.text("id")}));val last=incoming.lastOrNull()?.text("id")?:"";if(last!=lastRead){lastRead=last;Api.call("read",obj("peer" to selected))}}}}}
    fun run(block:suspend()->Unit){scope.launch {try{block();syncSession()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Operation failed";syncSession()}}}
    var pendingCall by remember {mutableStateOf<Pair<String,String>?>(null)}
    val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val requested=pendingCall;pendingCall=null
        if(requested!=null){
            val microphone=ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
            val camera=ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
            if(microphone&&(requested.second!="video"||camera))run {Api.call("call_start",obj("peer" to requested.first,"kind" to requested.second));refresh()}
            else error=if(!microphone)"Microphone permission is required for calls" else "Camera permission is required for video calls"
        }
    }
    LaunchedEffect(error){if(error.isNotEmpty()){snackbar.showSnackbar(error);error=""}}
    LaunchedEffect(activity.deepPeer){activity.deepPeer?.let {peer=it;activity.deepPeer=null}}
    LaunchedEffect(signedIn){
        if(!signedIn)return@LaunchedEffect
        if(Build.VERSION.SDK_INT>=33)permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        FirebaseMessaging.getInstance().token.addOnSuccessListener {token->run {Api.call("device",obj("token" to token))}}
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            launch {while(isActive){runCatching {refresh();Api.call("presence")}.onFailure {error=it.message?:"Reconnecting…";syncSession()};delay(60000)}}
            launch {Realtime.events().conflate().collect {delay(200);runCatching{refresh()}.onFailure{error=it.message?:"Reconnecting…";syncSession()}}}
        }
    }
    LaunchedEffect(peer){messages=emptyList();lastRead="";more=true;val selectedPeer=peer;if(selectedPeer!=null){runCatching {val loaded=(Api.call("messages",obj("peer" to selectedPeer)) as JSONArray).objects();if(peer==selectedPeer){messages=loaded;more=messages.size==50;Api.call("read",obj("peer" to selectedPeer))}}.onFailure {error=it.message?:"Could not load messages"}}}
    val me=snapshot?.optJSONObject("me");val people=snapshot?.optJSONArray("people")?.objects()?:emptyList();val friends=snapshot?.optJSONArray("friends")?.objects()?:emptyList();val selected=people.find {it.text("id")==peer};val calls=snapshot?.optJSONArray("calls")?.objects()?:emptyList();val call=calls.firstOrNull {it.text("status") in listOf("active","ringing")}
    BackHandler(peer!=null){peer=null}
    Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=Background,topBar={if(signedIn)TopAppBar(title={Text(if(peer!=null)selected?.text("username")?:"Conversation" else "BroTalk",fontWeight=FontWeight.Bold)},navigationIcon={if(peer!=null)ActionIcon("Back",Icons.AutoMirrored.Filled.ArrowBack){peer=null}},colors=TopAppBarDefaults.topAppBarColors(containerColor=Panel),actions={
        if(peer!=null){ActionIcon("Voice call",Icons.Default.Call){pendingCall=peer!! to "voice";permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))};ActionIcon("Video call",Icons.Default.Videocam){pendingCall=peer!! to "video";permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA))};ActionIcon("Block",Icons.Default.Block){modal="block"}}
        else {ActionIcon("Add friend",Icons.Default.PersonAdd){modal="add";search="";lookup=null};if(me?.optBoolean("owner")==true)ActionIcon("Owner",Icons.Default.Shield){run {users=(Api.call("owner_users") as JSONArray).objects();invites=(Api.call("owner_invites") as JSONArray).objects();generated="";modal="owner"}};ActionIcon("Settings",Icons.Default.Settings){modal="settings"}}
    })}){padding->
        if(!signedIn){AuthScreen({signedIn=true},{error=it});return@Scaffold}
        Column(Modifier.fillMaxSize().padding(padding).imePadding()){
            if(call!=null)CallPanel(call,me?.text("id")?:Api.me,people,activity,{run {refresh()}},{error=it})
            if(peer!=null){
                val listState=rememberLazyListState();LaunchedEffect(messages.lastOrNull()?.text("id")){if(messages.isNotEmpty())listState.animateScrollToItem(messages.size)}
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,contentPadding=PaddingValues(horizontal=16.dp,vertical=20.dp)){
                    item {if(more&&messages.isNotEmpty())TextButton(onClick={val first=messages.first();run {val older=(Api.call("messages",obj("peer" to peer,"before" to first.text("created_at"),"before_id" to first.text("id"))) as JSONArray).objects();messages=(older+messages).distinctBy{it.text("id")};more=older.size==50}}){Text("Load earlier messages")};Text(selected?.text("username")?:"Conversation",fontSize=27.sp,fontWeight=FontWeight.Bold);Text("Your private conversation",color=Color.Gray,modifier=Modifier.padding(top=7.dp,bottom=25.dp))}
                    items(messages,key={it.text("id")}){message->
                        val name=if(message.text("sender")==Api.me)me?.text("username")?:"You" else selected?.text("username")?:"Friend"
                        Row(Modifier.fillMaxWidth().padding(vertical=9.dp),horizontalArrangement=Arrangement.spacedBy(11.dp)){Avatar(name,34);Column(Modifier.weight(1f)){Row(verticalAlignment=Alignment.CenterVertically){Text(name,fontWeight=FontWeight.SemiBold,fontSize=13.sp);Spacer(Modifier.width(9.dp));Text(runCatching {Instant.parse(message.text("created_at")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}.getOrDefault(""),fontSize=10.sp,color=Color.Gray)};Text(message.text("body"),fontSize=14.sp,modifier=Modifier.padding(top=4.dp))}}
                    }
                }
                if(selected?.text("typing_peer")==Api.me&&runCatching {Instant.parse(selected.text("typing_at")).toEpochMilli()>System.currentTimeMillis()-6000}.getOrDefault(false))Text("${selected.text("username")} is typing…",fontSize=11.sp,color=Color.Gray,modifier=Modifier.padding(horizontal=16.dp))
                var lastTyping by remember {mutableLongStateOf(0)}
                Row(Modifier.padding(12.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){OutlinedTextField(draft,{draft=it.take(4000);if(System.currentTimeMillis()-lastTyping>3000){lastTyping=System.currentTimeMillis();run {Api.call("typing",obj("peer" to peer))}}},placeholder={Text("Message ${selected?.text("username")?:"friend"}")},modifier=Modifier.weight(1f),maxLines=5);ActionIcon("Send",Icons.AutoMirrored.Filled.Send){if(draft.isNotBlank()){val value=draft;val target=peer;draft="";run {try {Api.call("send",obj("peer" to target,"id" to UUID.randomUUID().toString(),"body" to value));refresh()}catch(e:Exception){draft=value;throw e}}}}}
            }else{
                Row(Modifier.padding(horizontal=16.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){FilterChip(!pending,{pending=false},label={Text("Friends")});FilterChip(pending,{pending=true},label={Text("Requests")})}
                val visible=friends.filter {it.text("status")==if(pending)"pending" else "accepted"}
                if(visible.isEmpty()){Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){Icon(Icons.Default.PeopleOutline,null,Modifier.size(72.dp),tint=Color(0xff747f9d));Text(if(pending)"No friend requests" else "A place for your people",fontSize=22.sp,modifier=Modifier.padding(top=22.dp));Text("Add a friend using their username.",color=Color.Gray,modifier=Modifier.padding(12.dp));Button(onClick={modal="add";search=""}){Text("Add a friend")}}}
                else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=16.dp)){items(visible,key={it.text("id")}){f->val other=if(f.text("requester")==Api.me)f.text("recipient")else f.text("requester");val p=people.find {it.text("id")==other};val name=p?.text("username")?:"Friend";Row(Modifier.fillMaxWidth().clickable(enabled=!pending){peer=other}.padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){Avatar(name);Column(Modifier.weight(1f)){Text(name,fontWeight=FontWeight.SemiBold);val online=runCatching{Instant.parse(p?.text("last_seen")).toEpochMilli()>System.currentTimeMillis()-90000}.getOrDefault(false);Text(if(pending)if(f.text("recipient")==Api.me)"Incoming request"else"Request sent"else if(online)"Online" else "Offline",color=Color.Gray,fontSize=12.sp)};if(pending){if(f.text("recipient")==Api.me)ActionIcon("Accept",Icons.Default.Check){run {Api.call("accept",obj("id" to f.text("id")));refresh()}};ActionIcon("Dismiss",Icons.Default.Close){run {Api.call("remove",obj("id" to f.text("id")));refresh()}}}else{ActionIcon("Message",Icons.Default.ChatBubbleOutline){peer=other}}};HorizontalDivider(color=Color(0xff373a42))}}
            }
        }
    }
    if(modal=="add")AlertDialog(onDismissRequest={modal=""},title={Text("Add a friend")},text={Column{Text("Enter their exact username.");OutlinedTextField(search,{search=it.take(24);lookup=null},label={Text("Username")},singleLine=true,modifier=Modifier.padding(top=16.dp));lookup?.let{Text("Found ${it.text("username")}",modifier=Modifier.padding(top=12.dp))}}},confirmButton={TextButton(onClick={run {if(lookup==null){val result=Api.call("lookup",obj("username" to search));if(result===JSONObject.NULL)error="Username not found"else lookup=result as JSONObject}else{Api.call("request",obj("peer" to lookup!!.text("id")));modal="";pending=true;refresh()}}}){Text(if(lookup==null)"Find friend"else"Send request")}},dismissButton={TextButton(onClick={modal=""}){Text("Cancel")}})
    if(modal=="block")AlertDialog(onDismissRequest={modal=""},title={Text("Block ${selected?.text("username")}? ")},text={Text("This ends your calls and removes the friendship.")},confirmButton={TextButton(onClick={run {Api.call("block",obj("peer" to peer));peer=null;modal="";refresh()}}){Text("Block")}},dismissButton={TextButton(onClick={modal=""}){Text("Cancel")}})
    if(modal=="owner")AlertDialog(onDismissRequest={modal=""},title={Text("Owner controls")},text={LazyColumn(Modifier.heightIn(max=450.dp)){
        item{Button(onClick={run {generated=(Api.call("owner_invite") as JSONObject).text("code");invites=(Api.call("owner_invites")as JSONArray).objects()}}){Text("Create invitation · 7 days")};if(generated.isNotEmpty()){Text(generated,fontSize=12.sp,modifier=Modifier.padding(vertical=15.dp));TextButton(onClick={clipboard.setText(AnnotatedString(generated))}){Text("Copy code")}}}
        item{Text("Invitations",fontWeight=FontWeight.Bold,modifier=Modifier.padding(vertical=10.dp))}
        items(invites){i->Row(verticalAlignment=Alignment.CenterVertically){Text(if(i.optBoolean("used"))"Used"else if(i.optBoolean("revoked"))"Revoked"else"Available",Modifier.weight(1f));if(!i.optBoolean("used")&&!i.optBoolean("revoked"))TextButton(onClick={run {Api.call("owner_revoke",obj("hash" to i.text("id")));invites=(Api.call("owner_invites")as JSONArray).objects()}}){Text("Revoke")}}}
        item{Text("Accounts",fontWeight=FontWeight.Bold,modifier=Modifier.padding(vertical=10.dp))}
        items(users){u->Column{Text(u.text("username"),fontWeight=FontWeight.SemiBold);if(u.text("id")!=Api.me)Row{TextButton(onClick={run {generated=(Api.call("owner_reset",obj("peer" to u.text("id")))as JSONObject).text("code")}}){Text("Reset code")};TextButton(onClick={run {Api.call("owner_disable",obj("peer" to u.text("id"),"disabled" to !u.optBoolean("disabled")));users=(Api.call("owner_users")as JSONArray).objects()}}){Text(if(u.optBoolean("disabled"))"Enable"else"Disable")}}}}
    }},confirmButton={TextButton(onClick={modal=""}){Text("Done")}})
    if(modal=="settings"){
        var old by remember {mutableStateOf("")};var new by remember {mutableStateOf("")}
        AlertDialog(
            onDismissRequest={modal=""},
            title={Text("Settings")},
            text={
                LazyColumn {
                    item {
                        Text("Signed in as ${me?.text("username")}")
                        Text("Change password",fontWeight=FontWeight.Bold,modifier=Modifier.padding(top=20.dp))
                        OutlinedTextField(old,{old=it},label={Text("Current password")},visualTransformation=PasswordVisualTransformation())
                        OutlinedTextField(new,{new=it},label={Text("New password")},visualTransformation=PasswordVisualTransformation())
                        TextButton(onClick={run {Api.call("password",obj("current_password" to old,"password" to new));modal=""}}) {
                            Text("Change password")
                        }
                        Text("Blocked users",fontWeight=FontWeight.Bold,modifier=Modifier.padding(top=16.dp))
                    }
                    val blocks=snapshot?.optJSONArray("blocks")?:JSONArray()
                    items((0 until blocks.length()).map {blocks.getString(it)}) { id ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(people.find {it.text("id")==id}?.text("username")?:id.take(8),Modifier.weight(1f))
                            TextButton(onClick={run {Api.call("unblock",obj("peer" to id));refresh()}}) {
                                Text("Unblock")
                            }
                        }
                    }
                    item {
                        TextButton(onClick={run {CallEngine.current?.stop();Api.logout();signedIn=false;snapshot=null;peer=null;modal=""}}) {
                            Icon(Icons.AutoMirrored.Filled.ExitToApp,null)
                            Text(" Log out")
                        }
                        Text("BroTalk 0.1.0",fontSize=11.sp,color=Color.Gray)
                    }
                }
            },
            confirmButton={TextButton(onClick={modal=""}){Text("Done")}}
        )
    }
}
@Composable private fun CallPanel(call:JSONObject,me:String,people:List<JSONObject>,activity:MainActivity,onRefresh:()->Unit,onError:(String)->Unit){
    val id=call.text("id");val incoming=call.text("callee")==me;val other=if(incoming)call.text("caller")else call.text("callee");val name=people.find {it.text("id")==other}?.text("username")?:"Friend";val scope=rememberCoroutineScope();val context=LocalContext.current
    var engine by remember(id){mutableStateOf<CallEngine?>(null)};var width by remember {mutableIntStateOf(1080)};var fps by remember {mutableIntStateOf(30)};var deviceAudio by remember {mutableStateOf(false)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){scope.launch{runCatching{Api.call("call_accept",obj("id" to id));onRefresh()}.onFailure{onError(it.message?:"Call unavailable")}}}else onError("Microphone permission is required")}
    val cameraPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)engine?.launch{engine?.enableCamera(true)}else onError("Camera permission is required to turn on video")}
    val projection=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->if(result.resultCode==Activity.RESULT_OK && result.data!=null)engine?.launch{engine?.share(result.data!!,width,fps,deviceAudio)}}
    LaunchedEffect(id,call.text("status")){if(call.text("status")=="active" && engine==null){val c=CallEngine(context.applicationContext,id,!incoming,call.text("kind")=="video"&&ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED);engine=c;c.start(call.text("transport"))}}
    LaunchedEffect(call.toString()){engine?.update(call)}
    LaunchedEffect(id,call.text("status")){if(call.text("status")=="ringing"){val remaining=runCatching{Instant.parse(call.text("created_at")).toEpochMilli()+45100-System.currentTimeMillis()}.getOrDefault(0);delay(remaining.coerceIn(0L,45100L));onRefresh()}}
    DisposableEffect(id){onDispose{engine?.stop()}}
    Column(Modifier.fillMaxWidth().background(Color(0xff191c22)).padding(14.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(call.text("status")=="ringing"){
            Text(name,fontWeight=FontWeight.SemiBold,fontSize=18.sp);Text(if(incoming)"Incoming ${call.text("kind")} call"else"Calling…",fontSize=12.sp,color=Color.Gray)
            Row{if(incoming)Button(onClick={permission.launch(if(call.text("kind")=="video")arrayOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA)else arrayOf(Manifest.permission.RECORD_AUDIO))},modifier=Modifier.padding(8.dp)){Text("Accept")};Button(onClick={scope.launch{runCatching{Api.call(if(incoming)"call_decline"else"call_end",obj("id" to id));onRefresh()}.onFailure{onError(it.message?:"Could not end call")}}},colors=ButtonDefaults.buttonColors(containerColor=Color(0xffb84653)),modifier=Modifier.padding(8.dp)){Text(if(incoming)"Decline"else"Cancel")}}
        }else engine?.let {c->
            Text("$name · ${c.status}",fontSize=11.sp,color=Color(0xffb1bbd1));Spacer(Modifier.height(10.dp))
            key(c.transport,c.renderVersion){VideoSurface(c,false,Modifier.fillMaxWidth().height(180.dp))}
            if(c.camera)key(c.transport,c.renderVersion,"local"){VideoSurface(c,true,Modifier.width(100.dp).height(70.dp))}
            Row(verticalAlignment=Alignment.CenterVertically){ActionIcon(if(c.muted)"Unmute"else"Mute",if(c.muted)Icons.Default.MicOff else Icons.Default.Mic){c.toggleMute()};ActionIcon("Camera",if(c.camera)Icons.Default.Videocam else Icons.Default.VideocamOff){if(!c.camera&&ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)cameraPermission.launch(Manifest.permission.CAMERA)else c.launch{c.enableCamera(!c.camera)}};ActionIcon("Switch camera",Icons.Default.Cameraswitch){c.flipCamera()};ActionIcon("Share screen",Icons.Default.ScreenShare){if(c.sharing)c.launch{c.stopShare()}else projection.launch(activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())};ActionIcon("Speaker",if(c.speaker)Icons.Default.VolumeUp else Icons.Default.Hearing){c.toggleSpeaker()};IconButton(onClick={c.hangup();onRefresh()}){Icon(Icons.Default.CallEnd,"End call",tint=Color(0xffed8e9b))}}
            Row{TextButton(onClick={width=if(width==720)1080 else if(width==1080)1440 else if(width==1440)0 else 720}){Text(if(width==0)"Source"else"${width}p")};TextButton(onClick={fps=if(fps==30)60 else 30}){Text("$fps FPS")}}
            if(Build.VERSION.SDK_INT>=29)Row(verticalAlignment=Alignment.CenterVertically){Checkbox(deviceAudio,{deviceAudio=it},enabled=!c.sharing);Text("Include device audio",fontSize=12.sp)}
            if(c.sharing)Text(if(c.sharingAudio)"Your screen and audio are being shared"else"Your screen is being shared",fontSize=11.sp,color=Color(0xff82c9a7))
            LaunchedEffect(c.error){if(c.error.isNotEmpty())onError(c.error)}
        }
    }
}
@Composable private fun VideoSurface(engine:CallEngine,local:Boolean,modifier:Modifier){var cleanup by remember{mutableStateOf<(() -> Unit)?>(null)};AndroidView(factory={ctx->SurfaceViewRenderer(ctx).also{cleanup=engine.attach(it,local)}},modifier=modifier);DisposableEffect(Unit){onDispose{cleanup?.invoke()}}}
