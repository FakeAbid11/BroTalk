package com.fakeabid11.brotalk

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.*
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
    var deepCall by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState);deepPeer=intent.getStringExtra("peer");deepCall=intent.getStringExtra("call_id");setContent { MaterialTheme(colorScheme=darkColorScheme(primary=Accent,background=Background,surface=Panel,surfaceVariant=Color(0xff343740))) { Surface(Modifier.fillMaxSize()) { BroTalk(this) } } } }
    override fun onStart() { super.onStart(); CallAlerts.setForeground(true) }
    override fun onStop() { CallAlerts.setForeground(false); super.onStop() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent);setIntent(intent);deepPeer=intent.getStringExtra("peer");deepCall=intent.getStringExtra("call_id");CallAlerts.hint() }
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
    val scope=rememberCoroutineScope();val clipboard=LocalClipboardManager.current;val context=LocalContext.current;val snackbar=remember {SnackbarHostState()};val latestPeer by rememberUpdatedState(peer);var lastRead by remember{mutableStateOf("")}
    var foregroundSync by remember { mutableStateOf<ForegroundSync?>(null) }
    var reconnecting by remember { mutableStateOf(false) }
    var openedCall by remember { mutableStateOf<String?>(null) }
    var loadedPeer by remember { mutableStateOf<String?>(null) }
    fun syncSession(){if(Api.session==null){foregroundSync?.close();CallAlerts.clear();CallEngine.current?.stop();signedIn=false;snapshot=null;peer=null;messages=emptyList();draft="";modal="";generated="";users=emptyList();invites=emptyList();activity.deepCall=null;openedCall=null}}
    fun refresh(){foregroundSync?.requestSnapshot();foregroundSync?.requestMessages()}
    fun run(block:suspend()->Unit){scope.launch {try{block();syncSession()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Operation failed";syncSession()}}}
    var pendingCall by remember {mutableStateOf<Pair<String,String>?>(null)}
    val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val requested=pendingCall;pendingCall=null
        if(requested!=null){
            val microphone=ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
            val camera=ContextCompat.checkSelfPermission(context,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
            if(microphone&&(requested.second!="video"||camera))run {Api.call("call_start",obj("peer" to requested.first,"kind" to requested.second));foregroundSync?.requestSnapshot()}
            else error=if(!microphone)"Microphone permission is required for calls" else "Camera permission is required for video calls"
        }
    }
    LaunchedEffect(error){if(error.isNotEmpty()){snackbar.showSnackbar(error);error=""}}
    LaunchedEffect(activity.deepPeer){activity.deepPeer?.let {peer=it;activity.deepPeer=null}}
    LaunchedEffect(signedIn){
        if(!signedIn)return@LaunchedEffect
        if(Build.VERSION.SDK_INT>=33)permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        val session=Api.sessionSnapshot()
        val revision=session.revision
        val actor=session.value?.optJSONObject("user")?.text("id").orEmpty()
        fun current()=Api.sessionRevision==revision&&Api.me==actor&&Api.session!=null
        FirebaseMessaging.getInstance().token.addOnSuccessListener {token->if(current())run {Api.call("device",obj("token" to token))}}
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            val sync=ForegroundSync(
                scope=this,
                snapshot={
                    if(!current()){syncSession();throw CancellationException("Session changed")}
                    val data=Api.call("snapshot") as JSONObject
                    currentCoroutineContext().ensureActive()
                    if(current()&&data.optJSONObject("me")?.text("id")==actor){
                        snapshot=data
                        reconnecting=false
                        val updatedCalls=data.optJSONArray("calls")?.objects()?:emptyList()
                        CallAlerts.reconcile(updatedCalls,actor)
                        activity.deepCall?.let { requested ->
                            if(updatedCalls.any {it.text("id")==requested&&it.text("status") in listOf("ringing","active")})openedCall=requested
                            activity.deepCall=null
                        }
                    }
                },
                messages={
                    val selected=latestPeer
                    if(selected!=null&&current()){
                        val incoming=(Api.call("messages",obj("peer" to selected)) as JSONArray).objects()
                        currentCoroutineContext().ensureActive()
                        if(current()&&latestPeer==selected){
                            messages=(messages+incoming).associateBy {it.text("id")}.values.sortedWith(compareBy({it.text("created_at")},{it.text("id")}))
                            if(loadedPeer!=selected){more=incoming.size==50;loadedPeer=selected}
                            val last=incoming.lastOrNull()?.text("id")?:""
                            if(last.isNotEmpty()&&last!=lastRead){Api.call("read",obj("peer" to selected));if(current()&&latestPeer==selected)lastRead=last}
                        }
                    }
                },
                onError={reconnecting=true;syncSession()},
                ringing={snapshot?.optJSONArray("calls")?.objects()?.any {it.text("status")=="ringing"}==true},
            )
            foregroundSync=sync
            try {
                launch {while(isActive){try{if(current())Api.call("presence")else syncSession()}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){syncSession()};delay(60000)}}
                launch {CallAlerts.refreshHints.collect {sync.requestSnapshot()}}
                launch {Realtime.events().collect {event->when(event){
                    RealtimeEvent.Subscribed->{sync.requestSnapshot();sync.requestMessages()}
                    RealtimeEvent.Disconnected->sync.requestSnapshot()
                    is RealtimeEvent.Changed->when(event.table){
                        "messages"->{sync.requestSnapshot();sync.requestMessages()}
                        "calls","profiles","friendships","blocks"->sync.requestSnapshot()
                    }
                }}}
                awaitCancellation()
            } finally {sync.close();if(foregroundSync===sync)foregroundSync=null}
        }
    }
    LaunchedEffect(peer){messages=emptyList();lastRead="";loadedPeer=null;more=true;foregroundSync?.requestMessages()}
    val me=snapshot?.optJSONObject("me");val people=snapshot?.optJSONArray("people")?.objects()?:emptyList();val friends=snapshot?.optJSONArray("friends")?.objects()?:emptyList();val selected=people.find {it.text("id")==peer};val calls=snapshot?.optJSONArray("calls")?.objects()?:emptyList();val call=calls.firstOrNull {it.text("status") in listOf("active","ringing")}
    var expandedCall by remember(call?.text("id")) { mutableStateOf(true) }
    LaunchedEffect(openedCall,call?.text("id")){if(openedCall!=null){if(call?.text("id")==openedCall)expandedCall=true;openedCall=null}}
    val callExpanded=call!=null&&expandedCall
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(call?.text("id"),callExpanded) { if(callExpanded) { keyboard?.hide();modal="" } }
    BackHandler(peer!=null&&!callExpanded){peer=null}
    Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=Background,contentWindowInsets=WindowInsets.safeDrawing,topBar={if(signedIn&&!callExpanded)TopAppBar(title={Text(if(peer!=null)selected?.text("username")?:"Conversation" else "BroTalk",fontWeight=FontWeight.Bold)},navigationIcon={if(peer!=null)ActionIcon("Back",Icons.AutoMirrored.Filled.ArrowBack){peer=null}},colors=TopAppBarDefaults.topAppBarColors(containerColor=Panel),actions={
        if(peer!=null){if(call==null){ActionIcon("Voice call",Icons.Default.Call){pendingCall=peer!! to "voice";permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))};ActionIcon("Video call",Icons.Default.Videocam){pendingCall=peer!! to "video";permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO,Manifest.permission.CAMERA))}};ActionIcon("Block",Icons.Default.Block){modal="block"}}
        else {ActionIcon("Add friend",Icons.Default.PersonAdd){modal="add";search="";lookup=null};if(me?.optBoolean("owner")==true)ActionIcon("Owner",Icons.Default.Shield){run {users=(Api.call("owner_users") as JSONArray).objects();invites=(Api.call("owner_invites") as JSONArray).objects();generated="";modal="owner"}};ActionIcon("Settings",Icons.Default.Settings){modal="settings"}}
    })}){padding->
        if(!signedIn){AuthScreen({signedIn=true},{error=it});return@Scaffold}
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(if(callExpanded)Modifier else Modifier.imePadding())){
            if(reconnecting)Text("Reconnecting…",color=Color(0xffffd180),modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp))
            // Keep the same call host mounted while switching between video and chat.
            if(call!=null)key(call.text("id")){CallHost(call,me?.text("id")?:Api.me,people,activity,expandedCall,{expandedCall=it},{foregroundSync?.requestSnapshot()},{error=it})}
            if(!callExpanded){
            if(peer!=null){
                val listState=rememberLazyListState();LaunchedEffect(messages.lastOrNull()?.text("id")){if(messages.isNotEmpty())listState.animateScrollToItem(messages.size)}
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,contentPadding=PaddingValues(horizontal=16.dp,vertical=20.dp)){
                    item {if(more&&messages.isNotEmpty())TextButton(onClick={val first=messages.first();val selectedPeer=peer;val revision=Api.sessionRevision;run {val older=(Api.call("messages",obj("peer" to selectedPeer,"before" to first.text("created_at"),"before_id" to first.text("id"))) as JSONArray).objects();if(peer==selectedPeer&&Api.sessionRevision==revision&&Api.session!=null){messages=(older+messages).distinctBy{it.text("id")};more=older.size==50}}}){Text("Load earlier messages")};Text(selected?.text("username")?:"Conversation",fontSize=27.sp,fontWeight=FontWeight.Bold);Text("Your private conversation",color=Color.Gray,modifier=Modifier.padding(top=7.dp,bottom=25.dp))}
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
                        Text("BroTalk ${BuildConfig.VERSION_NAME}",fontSize=11.sp,color=Color.Gray)
                    }
                }
            },
            confirmButton={TextButton(onClick={modal=""}){Text("Done")}}
        )
    }
}
