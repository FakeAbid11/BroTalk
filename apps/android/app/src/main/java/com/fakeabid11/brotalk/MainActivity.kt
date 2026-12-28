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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val Background = BroTalkColors.Background
private val Panel = BroTalkColors.Panel
class MainActivity : ComponentActivity() {
    var deepPeer by mutableStateOf<String?>(null)
    var deepCall by mutableStateOf<String?>(null)
    var windowFocused by mutableStateOf(false); private set
    override fun onWindowFocusChanged(hasFocus: Boolean) {super.onWindowFocusChanged(hasFocus);windowFocused=hasFocus}
    private fun readLink(value: Intent) {
        val session = Api.sessionSnapshot()
        val valid = notificationMatchesSession(
            value.getStringExtra("actor"), value.getLongExtra("revision", -1),
            if (value.hasExtra("login_generation")) value.getLongExtra("login_generation", -1) else null,
            value.hasExtra("call_id"), session.value?.optJSONObject("user")?.text("id").orEmpty(), session.versions,
        )
        deepPeer=if(valid)value.getStringExtra("peer") else null;deepCall=if(valid)value.getStringExtra("call_id") else null
    }
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState);readLink(intent);setContent { BroTalkTheme { Surface(Modifier.fillMaxSize()) { BroTalk(this) } } } }
    override fun onStart() { super.onStart(); CallAlerts.setForeground(true) }
    override fun onStop() { CallAlerts.setForeground(false); super.onStop() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent);setIntent(intent);readLink(intent);CallAlerts.hint() }
}
@Composable private fun Avatar(name: String, size: Int = 40) { BroTalkAvatar(name, size.dp) }
@Composable private fun ActionIcon(label: String, icon: ImageVector, action: () -> Unit) {
    IconButton(onClick = action, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, modifier = Modifier.size(24.dp), tint = BroTalkColors.Secondary)
    }
}
@Composable private fun AuthScreen(onLogin:()->Unit,onError:(String)->Unit){
    var mode by remember { mutableStateOf("login") };var username by remember {mutableStateOf("")};var password by remember {mutableStateOf("")};var code by remember {mutableStateOf("")};var busy by remember {mutableStateOf(false)};val scope=rememberCoroutineScope()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_brotalk), null, tint = Color.Unspecified, modifier = Modifier.size(48.dp))
                Text("BroTalk", style = MaterialTheme.typography.headlineMedium)
            }
            Text("Messages and calls for your circle", color = BroTalkColors.Secondary, modifier = Modifier.padding(top = 12.dp))
            Spacer(Modifier.height(32.dp))
            Text(if(mode=="login")"Log in" else if(mode=="register")"Join your friends" else if(mode=="bootstrap")"Set up owner account" else "Reset password", style = MaterialTheme.typography.headlineSmall)
            if (mode == "register") Text("Use the invitation shared with you", color = BroTalkColors.Secondary, modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(username,{username=it.take(24)},label={Text("Username")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=16.dp))
            OutlinedTextField(password,{password=it.take(128)},label={Text(if(mode=="reset")"New password" else "Password")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth().padding(top=12.dp))
            if(mode!="login")OutlinedTextField(code,{code=it},label={Text(if(mode=="register")"Invitation code" else if(mode=="bootstrap")"Owner setup code" else "Reset code")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=12.dp))
            Button(onClick={val submittedMode=mode;val submittedUsername=username;val submittedPassword=password;val submittedCode=code;busy=true;scope.launch {try{Api.auth(submittedMode,submittedUsername,submittedPassword,submittedCode);if(submittedMode=="reset"){mode="login";onError("Password reset. Log in now.")}else onLogin()}catch(cancelled:CancellationException){throw cancelled}catch(failure:Exception){onError(failure.message?:"Could not sign in")}finally{busy=false}}},enabled=!busy&&username.isNotBlank()&&password.isNotEmpty(),shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().padding(top=24.dp).heightIn(min=52.dp)){Text(if(busy)"Please wait…" else if(mode=="login")"Log in" else if(mode=="register")"Create account" else "Continue")}
            TextButton(enabled=!busy,onClick={mode=if(mode=="login")"register" else "login"}, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if(mode=="login")"Have an invitation? Create account" else "Back to log in") }
            if(mode=="login") {
                HorizontalDivider(color = BroTalkColors.Border, modifier = Modifier.padding(vertical = 8.dp))
                TextButton(enabled=!busy,onClick={mode="reset"}, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Forgot password?")}
                TextButton(enabled=!busy,onClick={mode="bootstrap";username="FakeAbid"}, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp), colors=ButtonDefaults.textButtonColors(contentColor=BroTalkColors.Secondary)){Text("Owner setup")}
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun BroTalk(activity: MainActivity){
    var signedIn by remember {mutableStateOf(Api.session!=null)};var snapshot by remember {mutableStateOf<JSONObject?>(null)};var peer by remember {mutableStateOf<String?>(null)};var modal by remember {mutableStateOf("")};var error by remember {mutableStateOf("")};var search by remember {mutableStateOf("")};var lookup by remember {mutableStateOf<JSONObject?>(null)};var generated by remember {mutableStateOf("")};var users by remember {mutableStateOf<List<JSONObject>>(emptyList())};var invites by remember {mutableStateOf<List<JSONObject>>(emptyList())};var pending by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope();val clipboard=LocalClipboardManager.current;val context=LocalContext.current;val snackbar=remember {SnackbarHostState()};val latestPeer by rememberUpdatedState(peer)
    var foregroundSync by remember { mutableStateOf<ForegroundSync?>(null) }
    var reconnecting by remember { mutableStateOf(false) }
    var openedCall by remember { mutableStateOf<String?>(null) }
    val account = Api.me
    val conversation = remember(account, peer) { Conversations.get(account, peer.orEmpty()) }
    var messages by conversation.messages
    var draft by conversation.draft
    var more by conversation.more
    val latestConversation by rememberUpdatedState(conversation)
    val latestModal by rememberUpdatedState(modal)
    val searchGeneration = remember { SearchGeneration() }
    var dialogError by remember { mutableStateOf("") }
    var dialogBusy by remember { mutableStateOf(false) }
    var dialogGeneration by remember { mutableLongStateOf(0) }
    var dialogJob by remember { mutableStateOf<Job?>(null) }
    var authRevision by remember { mutableLongStateOf(Api.sessionRevision) }
    var pendingCall by remember {mutableStateOf<Triple<String,String,CallSession>?>(null)}
    fun openDialog(value: String) { dialogJob?.cancel();dialogJob=null;dialogGeneration++;modal=value;dialogError="";dialogBusy=false;searchGeneration.invalidate();if(value=="add"){search="";lookup=null} }
    fun syncSession(){
        if(Api.session==null){
            foregroundSync?.close();CallAlerts.clear();CallRuntime.sessionEnded();Conversations.clear()
            openDialog("");search="";lookup=null;dialogError="";pendingCall=null
            signedIn=false;snapshot=null;peer=null;messages=emptyList();draft="";generated="";users=emptyList();invites=emptyList()
            activity.deepCall=null;activity.deepPeer=null;openedCall=null;pending=false;reconnecting=false
        }
    }
    fun refresh(){foregroundSync?.requestSnapshot();foregroundSync?.requestMessages()}
    fun run(block:suspend()->Unit){val revision=Api.sessionRevision;scope.launch(ApiRevision(revision)) {try{block();syncSession()}catch(e:CancellationException){syncSession();throw e}catch(e:Exception){error=e.message?:"Operation failed";syncSession()}}}
    fun dialogRun(block:suspend()->Unit){
        if(dialogBusy)return
        val version=dialogGeneration;val session=CallSession.capture()
        dialogError="";dialogBusy=true
        dialogJob=scope.launch(ApiRevision(session.revision)) {try {block();syncSession()}catch(cancelled:CancellationException){syncSession();throw cancelled}catch(failure:Exception){if(version==dialogGeneration&&session.isCurrent())dialogError=failure.message?:"Operation failed";syncSession()}finally{if(version==dialogGeneration)dialogBusy=false}}
    }
    fun sendMessage(target:ConversationState, selectedPeer:String, item:PendingMessage){
        val session=CallSession.capture()
        scope.launch {
            try {val result=Api.callAt(session.revision,"send",obj("peer" to selectedPeer,"id" to item.id,"body" to item.body)) as JSONObject
                if(session.isCurrent()){target.sent(item.id,result);refresh()}
            }catch(cancelled:CancellationException){target.failed(item.id,"Send interrupted. Retry when connected.");syncSession();throw cancelled}
            catch(failure:Exception){if(session.isCurrent())target.failed(item.id,failure.message?:"Message could not be sent");syncSession()}
        }
    }

    val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val requested=pendingCall;pendingCall=null
        if(requested!=null && requested.third.isCurrent() && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)){
            val missing = CallPermissions.missingReason(context, requested.second)
            if (missing != null) error = missing
            else try {
                CallRuntime.request(context, requested.third, "call_start", obj("peer" to requested.first, "kind" to requested.second))
            } catch (failure: Exception) { error = failure.message ?: "Call unavailable" }
        }
    }
    fun requestCall(kind: String) {
        val recipient = peer ?: return
        pendingCall = Triple(recipient, kind, CallSession.capture())
        try { permissions.launch(CallPermissions.required(kind)) }
        catch (failure: Exception) {
            pendingCall = null
            error = failure.message ?: "Could not request call permissions"
        }
    }
    LaunchedEffect(error){if(error.isNotEmpty()){snackbar.showSnackbar(error);error=""}}
    LaunchedEffect(activity.deepPeer){activity.deepPeer?.let {peer=it;activity.deepPeer=null}}
    LaunchedEffect(CallRuntime.error){CallRuntime.error.takeIf {it.isNotEmpty()}?.let {error=it;CallRuntime.error=""}}
    LaunchedEffect(signedIn,authRevision){
        if(!signedIn)return@LaunchedEffect
        if(Build.VERSION.SDK_INT>=33)permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        CallRuntime.reconcileInterrupted(context)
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
                        CallAlerts.reconcile(updatedCalls.filter {it.text("id") !in CallRuntime.dismissed},actor)
                        // Once answered (including on another device), stale ringing
                        // snapshots must never offer this call for acceptance again.
                        updatedCalls.filter { it.text("callee") == actor && it.text("status") == "active" }
                            .forEach { if (it.text("id") !in CallRuntime.dismissed) CallRuntime.dismissed += it.text("id") }
                        updatedCalls.forEach {CallRuntime.coordinator?.update(it)}
                        activity.deepCall?.let { requested ->
                            if(updatedCalls.any {it.text("id")==requested&&it.text("status") in listOf("ringing","active")})openedCall=requested
                            activity.deepCall=null
                        }
                    }
                },
                messages={
                    val selected=latestPeer
                    val target=latestConversation
                    if(selected!=null&&current()){
                        val cursor=target.confirmed
                        val body=obj("peer" to selected)
                        if(cursor!=null){body.put("after",cursor.at);body.put("after_id",cursor.id)}
                        val incoming=(Api.callAt(revision,"messages",body) as JSONArray).objects()
                        currentCoroutineContext().ensureActive()
                        if(current()&&latestPeer==selected&&latestConversation===target){
                            target.receive(incoming)
                            if(incoming.size==50) launch {delay(250);if(current()&&latestPeer==selected)foregroundSync?.requestMessages()}
                        }
                    }
                },                onError={reconnecting=true;syncSession()},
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
    LaunchedEffect(account,peer){foregroundSync?.requestMessages()}
    val me=snapshot?.optJSONObject("me");val people=snapshot?.optJSONArray("people")?.objects()?:emptyList();val friends=snapshot?.optJSONArray("friends")?.objects()?:emptyList();val selected=people.find {it.text("id")==peer};val calls=snapshot?.optJSONArray("calls")?.objects()?:emptyList();val call=CallRuntime.coordinator?.takeIf {it.session.isCurrent()&&!it.closed}?.call ?: calls.firstOrNull {it.text("status")=="ringing" && it.text("id") !in CallRuntime.dismissed}
    var expandedCall by remember(call?.text("id")) { mutableStateOf(true) }
    LaunchedEffect(openedCall,call?.text("id")){if(openedCall!=null){if(call?.text("id")==openedCall)expandedCall=true;openedCall=null}}
    val callExpanded=call!=null&&expandedCall
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(call?.text("id"),callExpanded) { if(callExpanded) { keyboard?.hide();openDialog("") } }
    BackHandler(peer!=null&&!callExpanded){peer=null}
    Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=Background,contentWindowInsets=WindowInsets.safeDrawing,topBar={if(signedIn&&!callExpanded)TopAppBar(title={Text(if(peer!=null)selected?.text("username")?:"Conversation" else "BroTalk",style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)},navigationIcon={if(peer!=null)ActionIcon("Back",Icons.AutoMirrored.Filled.ArrowBack){peer=null}},colors=TopAppBarDefaults.topAppBarColors(containerColor=Panel),actions={
        if (peer != null) {
            if (call == null) {
                ActionIcon("Voice call", Icons.Default.Call) { requestCall("voice") }
                ActionIcon("Video call", Icons.Default.Videocam) { requestCall("video") }
            }
            ActionIcon("Block", Icons.Default.Block) { openDialog("block") }
        }
        else {ActionIcon("Add friend",Icons.Default.PersonAdd){openDialog("add")};if(me?.optBoolean("owner")==true)ActionIcon("Owner",Icons.Default.Shield){openDialog("owner");generated="";users=emptyList();invites=emptyList();dialogRun {val version=dialogGeneration;val loadedUsers=(Api.call("owner_users") as JSONArray).objects();val loadedInvites=(Api.call("owner_invites") as JSONArray).objects();if(version==dialogGeneration){users=loadedUsers;invites=loadedInvites}}};ActionIcon("Settings",Icons.Default.Settings){openDialog("settings")}}
    })}){padding->
        if(!signedIn){AuthScreen({authRevision=Api.sessionRevision;signedIn=true},{error=it});return@Scaffold}
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(if(callExpanded)Modifier else Modifier.imePadding())){
            if(CallRuntime.notice.isNotEmpty())Text(CallRuntime.notice,color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp))
            if(reconnecting)Text("Reconnecting…",color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodySmall,modifier=Modifier.fillMaxWidth().background(BroTalkColors.Raised).padding(horizontal=16.dp,vertical=8.dp))
            // Keep the same call host mounted while switching between video and chat.
            if(call!=null)key(call.text("id")){CallHost(call,me?.text("id")?:Api.me,people,activity,expandedCall,{expandedCall=it},{foregroundSync?.requestSnapshot()},{error=it})}
            if(!callExpanded){
            if(peer!=null){
                val listState=key(account,peer){rememberLazyListState()}
                var loadedOnce by remember(account,peer){mutableStateOf(false)}
                LaunchedEffect(account,peer,messages.lastOrNull()?.text("id"),conversation.pending.size){
                    val lastVisible=listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:0
                    val nearBottom=lastVisible>=listState.layoutInfo.totalItemsCount-3
                    if((messages.isNotEmpty()||conversation.pending.isNotEmpty())&&(!loadedOnce||nearBottom)){listState.scrollToItem(messages.size+conversation.pending.size);loadedOnce=true}
                }
                LaunchedEffect(account,peer,modal,callExpanded,conversation,activity.windowFocused){
                    if(modal.isNotEmpty()||callExpanded||!activity.windowFocused)return@LaunchedEffect
                    val selectedPeer=peer?:return@LaunchedEffect
                    val session=CallSession.capture()
                    activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
                        snapshotFlow {
                            listState.layoutInfo.visibleItemsInfo.mapNotNull {info->messages.find {it.text("id")==info.key && it.text("sender")==selectedPeer}}
                                .maxWithOrNull(compareBy({it.text("created_at")},{it.text("id")}))?.text("id")
                        }.collectLatest {id->
                            if(id!=null&&id!=conversation.lastRead&&session.isCurrent()&&latestModal.isEmpty()){
                                delay(250)
                                var retry=0
                                while(currentCoroutineContext().isActive&&session.isCurrent()&&activity.windowFocused&&latestPeer==selectedPeer&&latestModal.isEmpty()&&conversation.lastRead!=id){
                                    try {
                                        withTimeout(10_000){Api.callAt(session.revision,"read",obj("peer" to selectedPeer,"message_id" to id))}
                                        if(session.isCurrent()){conversation.lastRead=id;foregroundSync?.requestSnapshot()}
                                    }catch(cancelled:CancellationException){if(cancelled !is TimeoutCancellationException)throw cancelled}
                                    catch(_:Exception){}
                                    if(conversation.lastRead!=id)delay(longArrayOf(1_000,3_000,10_000,30_000)[(retry++).coerceAtMost(3)])
                                }
                            }
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,contentPadding=PaddingValues(horizontal=16.dp,vertical=20.dp)){
                    item {
                        if(more&&messages.isNotEmpty())TextButton(onClick={
                            if(!conversation.historyBusy){
                                val first=messages.first();val selectedPeer=peer;val revision=Api.sessionRevision;val target=conversation
                                val anchor=listState.firstVisibleItemIndex;val offset=listState.firstVisibleItemScrollOffset
                                target.historyBusy=true
                                run {
                                    try {
                                        val older=(Api.callAt(revision,"messages",obj("peer" to selectedPeer,"before" to first.text("created_at"),"before_id" to first.text("id"))) as JSONArray).objects()
                                        if(peer==selectedPeer&&Api.sessionRevision==revision&&Api.session!=null){
                                            val added=older.count {old->target.messages.value.none {it.text("id")==old.text("id")}}
                                            target.merge(older);target.more.value=older.size==50;listState.scrollToItem(anchor+added,offset)
                                        }
                                    } finally {target.historyBusy=false}
                                }
                            }
                        }){Text("Earlier messages")}
                        Avatar(selected?.text("username") ?: "Friend",64)
                        Text(selected?.text("username")?:"Conversation",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.padding(top=16.dp))
                        Text("Messages between you and ${selected?.text("username") ?: "your friend"}",color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(top=8.dp,bottom=24.dp))
                    }
                    items(messages,key={it.text("id")}){message->
                        val name=if(message.text("sender")==Api.me)me?.text("username")?:"You" else selected?.text("username")?:"Friend"
                        Row(Modifier.fillMaxWidth().padding(vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            Avatar(name,32)
                            Column(Modifier.weight(1f)){
                                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    Text(name,style=MaterialTheme.typography.titleSmall,modifier=Modifier.weight(1f,false),maxLines=1,overflow=TextOverflow.Ellipsis)
                                    Text(runCatching {Instant.parse(message.text("created_at")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}.getOrDefault(""),style=MaterialTheme.typography.bodySmall.copy(fontFeatureSettings="tnum"),color=BroTalkColors.Muted)
                                }
                                Text(message.text("body"),style=MaterialTheme.typography.bodyLarge,modifier=Modifier.padding(top=4.dp))
                            }
                        }
                    }
                    items(conversation.pending,key={"pending:${it.id}"}) { item ->
                        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text(item.body,maxLines=2,overflow=TextOverflow.Ellipsis);Text(if(item.sending)"Sending…" else item.error,color=if(item.sending)BroTalkColors.Muted else BroTalkColors.Danger,style=MaterialTheme.typography.bodySmall)}
                            if(!item.sending)TextButton(onClick={val selectedPeer=peer;conversation.retry(item.id)?.let {if(selectedPeer!=null)sendMessage(conversation,selectedPeer,it)}}){Text("Retry")}
                        }
                    }
                }
                if(selected?.text("typing_peer")==Api.me&&runCatching {Instant.parse(selected.text("typing_at")).toEpochMilli()>System.currentTimeMillis()-6000}.getOrDefault(false))Text("${selected.text("username")} is typing…",style=MaterialTheme.typography.bodySmall,color=BroTalkColors.Muted,modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp))
                var lastTyping by remember {mutableLongStateOf(0)}
                HorizontalDivider(color=BroTalkColors.Border)
                Row(Modifier.fillMaxWidth().background(Panel).padding(12.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(draft,{draft=it.take(4000);if(System.currentTimeMillis()-lastTyping>3000){lastTyping=System.currentTimeMillis();run {Api.callAt(Api.sessionRevision,"typing",obj("peer" to peer))}}},placeholder={Text("Message ${selected?.text("username")?:"friend"}")},modifier=Modifier.weight(1f),maxLines=5)
                    FilledIconButton(
                        onClick={peer?.let {selectedPeer->conversation.beginSend()?.let {sendMessage(conversation,selectedPeer,it)}}},
                        enabled=draft.isNotBlank(),
                        modifier=Modifier.size(56.dp),
                        shape=MaterialTheme.shapes.small,
                    ) { Icon(Icons.AutoMirrored.Filled.Send,"Send message",modifier=Modifier.size(24.dp)) }
                }
            }else{
                Row(Modifier.padding(horizontal=16.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(!pending,{pending=false},label={Text("Friends")},modifier=Modifier.heightIn(min=48.dp))
                    FilterChip(pending,{pending=true},label={Text("Requests")},modifier=Modifier.heightIn(min=48.dp))
                }
                val visible=friends.filter {it.text("status")==if(pending)"pending" else "accepted"}
                if(visible.isEmpty()) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(painterResource(R.drawable.ic_brotalk),null,tint=Color.Unspecified,modifier=Modifier.size(64.dp))
                        Text(if(pending)"No friend requests" else "Start with a friend",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.padding(top=24.dp))
                        Text(if(pending)"Your sent and received requests appear here" else "Find someone by username to start a conversation",color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodyMedium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.padding(top=8.dp,bottom=24.dp))
                        Button(onClick={openDialog("add")},shape=MaterialTheme.shapes.small,modifier=Modifier.heightIn(min=48.dp)){Text("Add a friend")}
                    }
                } else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=16.dp)) {
                    items(visible,key={it.text("id")}) { f ->
                        val other=if(f.text("requester")==Api.me)f.text("recipient")else f.text("requester")
                        val p=people.find {it.text("id")==other}
                        val name=p?.text("username")?:"Friend"
                        Row(Modifier.fillMaxWidth().clickable(enabled=!pending){peer=other}.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Avatar(name)
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text(name,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                                val online=runCatching{Instant.parse(p?.text("last_seen")).toEpochMilli()>System.currentTimeMillis()-90000}.getOrDefault(false)
                                Text(if(pending)if(f.text("recipient")==Api.me)"Incoming request"else"Request sent"else if(online)"Online" else "Offline",color=if(!pending&&online)BroTalkColors.Positive else BroTalkColors.Muted,style=MaterialTheme.typography.bodySmall)
                            }
                            if(pending) {
                                if(f.text("recipient")==Api.me)ActionIcon("Accept request",Icons.Default.Check){run {Api.call("accept",obj("id" to f.text("id")));refresh()}}
                                ActionIcon("Dismiss request",Icons.Default.Close){run {Api.call("remove",obj("id" to f.text("id")));refresh()}}
                            } else {val unread=snapshot?.optJSONObject("unread")?.optInt(other)?:0;if(unread>0)Badge {Text(unread.toString())};ActionIcon("Message",Icons.Default.ChatBubbleOutline){peer=other}}
                        }
                        HorizontalDivider(color=BroTalkColors.Border)
                    }
                }
            }
            }
        }
    }
    if(modal=="add")AlertDialog(
        onDismissRequest={openDialog("")},title={Text("Add a friend")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text("Find a friend by their exact username",color=BroTalkColors.Secondary)
            OutlinedTextField(search,{search=it.take(24);lookup=null;dialogError="";dialogBusy=false;dialogJob?.cancel();dialogGeneration++;searchGeneration.invalidate()},label={Text("Username")},singleLine=true,modifier=Modifier.fillMaxWidth().padding(top=16.dp))
            if(dialogError.isNotEmpty())Text(dialogError,color=BroTalkColors.Danger,modifier=Modifier.padding(top=12.dp))
            lookup?.let{Row(Modifier.padding(top=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){Avatar(it.text("username"));Text(it.text("username"),style=MaterialTheme.typography.titleMedium)}}
        }},
        confirmButton={TextButton(enabled=!dialogBusy&&search.isNotBlank(),onClick={
            val query=search;val version=searchGeneration.invalidate();val found=lookup;val session=CallSession.capture()
            dialogRun {
                if(found==null){val result=Api.callAt(session.revision,"lookup",obj("username" to query));if(searchGeneration.isCurrent(version)&&modal=="add"&&search==query){if(result===JSONObject.NULL)dialogError="Username not found"else lookup=result as JSONObject}}
                else{Api.callAt(session.revision,"request",obj("peer" to found.text("id")));if(searchGeneration.isCurrent(version)&&modal=="add"){openDialog("");pending=true;refresh()}}
            }
        }){Text(if(dialogBusy)"Please wait…"else if(lookup==null)"Find friend"else"Send request")}},
        dismissButton={TextButton(onClick={openDialog("")}){Text("Cancel")}})
    if(modal=="block")AlertDialog(onDismissRequest={openDialog("")},title={Text("Block ${selected?.text("username")}? ")},text={Text("This ends your calls and removes the friendship.")},confirmButton={TextButton(enabled=!dialogBusy,onClick={dialogRun {Api.call("block",obj("peer" to peer));peer=null;openDialog("");refresh()}}){Text("Block")}},dismissButton={TextButton(onClick={openDialog("")}){Text("Cancel")}})
    if(modal=="owner")AlertDialog(onDismissRequest={openDialog("")},title={Text("Owner controls")},text={LazyColumn(Modifier.heightIn(max=448.dp)){
        item {if(dialogError.isNotEmpty())Text(dialogError,color=BroTalkColors.Danger,modifier=Modifier.padding(bottom=12.dp))}
        item{Button(enabled=!dialogBusy,onClick={dialogRun {generated=(Api.call("owner_invite") as JSONObject).text("code");invites=(Api.call("owner_invites")as JSONArray).objects()}},shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Create invitation")};Text("Invitations expire after 7 days",color=BroTalkColors.Muted,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(top=8.dp));if(generated.isNotEmpty()){Surface(color=BroTalkColors.Raised,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().padding(top=16.dp)){Column(Modifier.padding(16.dp)){Text(generated,style=MaterialTheme.typography.bodySmall.copy(fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace));TextButton(onClick={clipboard.setText(AnnotatedString(generated))}){Text("Copy code")}}}}}
        item{Text("Invitations",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))}
        items(invites){i->Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){Text(if(i.optBoolean("used"))"Used"else if(i.optBoolean("revoked"))"Revoked"else"Available",Modifier.weight(1f),color=BroTalkColors.Secondary);if(!i.optBoolean("used")&&!i.optBoolean("revoked"))TextButton(enabled=!dialogBusy,onClick={dialogRun {Api.call("owner_revoke",obj("hash" to i.text("id")));invites=(Api.call("owner_invites")as JSONArray).objects()}}){Text("Revoke")}}}
        item{HorizontalDivider(color=BroTalkColors.Border,modifier=Modifier.padding(top=16.dp));Text("Accounts",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))}
        items(users){u->Column(Modifier.padding(vertical=8.dp)){Text(u.text("username"),style=MaterialTheme.typography.titleSmall);if(u.text("id")!=Api.me)Column{TextButton(enabled=!dialogBusy,onClick={dialogRun {generated=(Api.call("owner_reset",obj("peer" to u.text("id")))as JSONObject).text("code")}}){Text("Reset code")};TextButton(enabled=!dialogBusy,onClick={dialogRun {Api.call("owner_disable",obj("peer" to u.text("id"),"disabled" to !u.optBoolean("disabled")));users=(Api.call("owner_users")as JSONArray).objects()}}){Text(if(u.optBoolean("disabled"))"Enable account"else"Disable account")}}}}
    }},confirmButton={TextButton(onClick={openDialog("")}){Text("Done")}})
    if(modal=="settings"){
        var old by remember {mutableStateOf("")};var new by remember {mutableStateOf("")}
        val settingsList=rememberLazyListState()
        val errorBringIntoView=remember { BringIntoViewRequester() }
        AlertDialog(
            onDismissRequest={openDialog("")},
            title={Text("Settings")},
            text={
                val focusManager=LocalFocusManager.current
                val keyboardController=LocalSoftwareKeyboardController.current
                LaunchedEffect(dialogError){
                    if(dialogError.isNotEmpty()){
                        focusManager.clearFocus(force=true)
                        keyboardController?.hide()
                        withFrameNanos { }
                        settingsList.scrollToItem(1)
                        withFrameNanos { }
                        errorBringIntoView.bringIntoView()
                    }
                }
                LazyColumn(state=settingsList,modifier=Modifier.testTag("settings-content")) {
                    item("profile") {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Avatar(me?.text("username") ?: "You")
                            Column {
                                Text(me?.text("username") ?: "You",style=MaterialTheme.typography.titleMedium)
                                Text("Signed in",style=MaterialTheme.typography.bodySmall,color=BroTalkColors.Muted)
                            }
                        }
                    }
                    item("error") {
                        if(dialogError.isNotEmpty())Text(dialogError,color=BroTalkColors.Danger,modifier=Modifier.padding(top=12.dp).bringIntoViewRequester(errorBringIntoView))
                    }
                    item("audio") {
                        Text("Audio", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
                        NoiseSuppressionSwitch()
                        HorizontalDivider(color = BroTalkColors.Border, modifier = Modifier.padding(top = 16.dp))
                    }
                    item("password-heading") {
                        Text("Change password",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                    }
                    item("current-password") {
                        OutlinedTextField(old,{old=it},label={Text("Current password")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth())
                    }
                    item("new-password") {
                        OutlinedTextField(new,{new=it},label={Text("New password")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),modifier=Modifier.fillMaxWidth().padding(top=12.dp))
                    }
                    item("change-password") {
                        TextButton(enabled=!dialogBusy,onClick={dialogRun {Api.call("password",obj("current_password" to old,"password" to new));openDialog("")}}) {
                            Text("Change password")
                        }
                    }
                    item("blocks-heading") {
                        HorizontalDivider(color=BroTalkColors.Border,modifier=Modifier.padding(top=16.dp))
                        Text("Blocked users",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                    }
                    val blocks=snapshot?.optJSONArray("blocks")?:JSONArray()
                    items((0 until blocks.length()).map {blocks.getString(it)}) { id ->
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(snapshot?.optJSONArray("blocked_profiles")?.objects()?.find {it.text("id")==id}?.text("username")?:people.find {it.text("id")==id}?.text("username")?:"Blocked account",Modifier.weight(1f))
                            TextButton(enabled=!dialogBusy,onClick={dialogRun {Api.call("unblock",obj("peer" to id));refresh()}}) {
                                Text("Unblock")
                            }
                        }
                    }
                    item {
                        if(blocks.length()==0)Text("No blocked users",color=BroTalkColors.Muted,style=MaterialTheme.typography.bodyMedium)
                        HorizontalDivider(color=BroTalkColors.Border,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                        TextButton(enabled=!dialogBusy,onClick={dialogRun {CallRuntime.sessionEnded();Api.logout();Conversations.clear();signedIn=false;snapshot=null;peer=null;openDialog("")}}) {
                            Icon(Icons.AutoMirrored.Filled.ExitToApp,null)
                            Spacer(Modifier.width(8.dp))
                            Text("Log out")
                        }
                        Text("BroTalk ${BuildConfig.VERSION_NAME}",style=MaterialTheme.typography.bodySmall,color=BroTalkColors.Muted,modifier=Modifier.padding(top=8.dp))
                    }
                }
            },
            confirmButton={TextButton(onClick={openDialog("")}){Text("Done")}}
        )
    }
}
