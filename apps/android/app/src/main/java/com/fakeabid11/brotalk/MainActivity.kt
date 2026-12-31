package com.fakeabid11.brotalk

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

class MainActivity : ComponentActivity() {
    var deepPeer by mutableStateOf<String?>(null)
    var deepCall by mutableStateOf<String?>(null)
    var incomingAction: String? = null
    var windowFocused by mutableStateOf(false); private set
    override fun onWindowFocusChanged(hasFocus: Boolean) {super.onWindowFocusChanged(hasFocus);windowFocused=hasFocus}
    private fun readLink(value: Intent) {
        val session = Api.sessionSnapshot()
        val incoming = value.component?.className == "$packageName.IncomingCallAction" &&
            value.hasExtra("actor") && value.hasExtra("login_generation")
        val valid = notificationMatchesSession(
            value.getStringExtra("actor"), value.getLongExtra("revision", -1),
            if (value.hasExtra("login_generation")) value.getLongExtra("login_generation", -1) else null,
            value.hasExtra("call_id") && !incoming, session.value?.optJSONObject("user")?.text("id").orEmpty(), session.versions,
        )
        incomingAction = if (incoming && valid) value.action else null
        deepPeer=if(valid)value.getStringExtra("peer") else null;deepCall=if(valid)value.getStringExtra("call_id") else null
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A restored task can retain its original notification intent. Consume
        // actions on fresh launches and onNewIntent only, without mutating it.
        val restored = savedInstanceState != null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (!restored || intent.component?.className != "$packageName.IncomingCallAction") readLink(intent)
        setContent { BroTalkTheme { Surface(Modifier.fillMaxSize()) { BroTalk(this) } } }
    }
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
@Composable
private fun AuthScreen(onLogin: () -> Unit, onError: (String) -> Unit) {
    var mode by remember { mutableStateOf("login") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    fun changeMode(next: String) {
        if (mode == "bootstrap" || next == "bootstrap") username = if (next == "bootstrap") "FakeAbid" else ""
        mode = next
        code = ""
        password = ""
        keyboard?.hide()
    }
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
            Text(
                "Private messages and calls with friends", color = BroTalkColors.Secondary,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(32.dp))
            val title = when (mode) {
                "register" -> "Create account"
                "bootstrap" -> "Set up owner account"
                "reset" -> "Reset password"
                else -> "Log in"
            }
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (mode != "login") {
                Text(
                    when (mode) {
                        "register" -> "Enter the one-time invitation code from the owner"
                        "bootstrap" -> "Use your private owner setup code"
                        else -> "Ask the owner for a reset code. It expires in 30 minutes."
                    },
                    color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            OutlinedTextField(
                username, { username = it.take(24) }, label = { Text("Username") },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            OutlinedTextField(
                password, { password = it.take(128) },
                label = { Text(if (mode == "reset") "New password" else "Password") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            if (mode != "login") {
                val codeLabel = when (mode) {
                    "register" -> "Invitation code"
                    "bootstrap" -> "Owner setup code"
                    else -> "Reset code"
                }
                OutlinedTextField(
                    code, { code = it }, label = { Text(codeLabel) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
            Button(
                onClick = {
                    val submittedMode = mode
                    val submittedUsername = username
                    val submittedPassword = password
                    val submittedCode = code
                    busy = true
                    keyboard?.hide()
                    scope.launch {
                        try {
                            Api.auth(submittedMode, submittedUsername, submittedPassword, submittedCode)
                            if (submittedMode == "reset") {
                                changeMode("login")
                                onError("Password reset. Log in now.")
                            } else onLogin()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            onError(failure.message ?: "Could not sign in")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && username.isNotBlank() && password.isNotEmpty() && (mode == "login" || code.isNotBlank()),
                shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(top = 24.dp).heightIn(min = 52.dp),
            ) { Text(if (busy) "Please wait…" else title) }
            TextButton(
                enabled = !busy, onClick = { changeMode(if (mode == "login") "register" else "login") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            ) { Text(if (mode == "login") "Have an invitation? Create account" else "Back to log in") }
            if (mode == "login") {
                HorizontalDivider(color = BroTalkColors.Border, modifier = Modifier.padding(vertical = 8.dp))
                TextButton(enabled = !busy, onClick = { changeMode("reset") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Forgot password?")
                }
                TextButton(
                    enabled = !busy, onClick = { changeMode("bootstrap") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = BroTalkColors.Secondary),
                ) { Text("Owner setup") }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun BroTalk(activity: MainActivity){
    val panel = BroTalkColors.Panel
    var signedIn by remember {mutableStateOf(Api.session!=null)};var snapshot by remember {mutableStateOf<JSONObject?>(null)};var peer by remember {mutableStateOf<String?>(null)};var modal by remember {mutableStateOf("")};var error by remember {mutableStateOf("")};var search by remember {mutableStateOf("")};var lookup by remember {mutableStateOf<JSONObject?>(null)};var users by remember {mutableStateOf<List<JSONObject>>(emptyList())};var invites by remember {mutableStateOf<List<JSONObject>>(emptyList())};var pending by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope();val clipboard=LocalClipboardManager.current;val context=LocalContext.current;val snackbar=remember {SnackbarHostState()};val latestPeer by rememberUpdatedState(peer)
    var foregroundSync by remember { mutableStateOf<ForegroundSync?>(null) }
    var reconnecting by remember { mutableStateOf(false) }
    var openedCall by remember { mutableStateOf<String?>(null) }
    var answerFromNotification by remember { mutableStateOf<String?>(null) }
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
            signedIn=false;snapshot=null;peer=null;messages=emptyList();draft="";users=emptyList();invites=emptyList()
            activity.deepCall=null;activity.deepPeer=null;openedCall=null;pending=false;reconnecting=false
            activity.incomingAction=null;answerFromNotification=null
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
            try {val result=Api.callAt(session.revision,"send",item.request(selectedPeer)) as JSONObject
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
        if (Build.VERSION.SDK_INT >= 33 && activity.incomingAction == null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        CallRuntime.reconcileInterrupted(context)
        val session=Api.sessionSnapshot()
        val revision=session.revision
        val actor=session.value?.optJSONObject("user")?.text("id").orEmpty()
        fun current()=Api.sessionRevision==revision&&Api.me==actor&&Api.session!=null
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            PushRegistration.schedule(context)
            val sync=ForegroundSync(
                scope=this,
                snapshot={
                    if(!current()){syncSession();throw CancellationException("Session changed")}
                    val requestedCall = activity.deepCall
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
                        activity.deepCall?.takeIf { it == requestedCall }?.let { requested ->
                            val action = activity.incomingAction
                            activity.incomingAction = null
                            activity.deepCall=null
                            val ringing = updatedCalls.firstOrNull {
                                it.text("id") == requested && it.text("callee") == actor && requested !in CallRuntime.dismissed &&
                                    CallPolicy.canRing(it.text("status"), it.text("created_at"))
                            }
                            if (ringing != null && action == "DECLINE") {
                                CallAlerts.actionStarted(requested)
                                try {
                                    val result = Api.callAt(revision, "call_decline", obj("id" to requested)) as JSONObject
                                    if (current()) {
                                        CallRuntime.dismissed += requested
                                        CallAlerts.actionSucceeded(requested)
                                        CallRuntime.coordinator?.update(result)
                                    }
                                } finally {
                                    if (current() && requested !in CallRuntime.dismissed) CallAlerts.actionFailed(requested)
                                }
                            } else if (ringing != null) {
                                openedCall = requested
                                if (action == "ANSWER") answerFromNotification = requested
                            }
                        }
                    }
                },
                messages={
                    val selected=latestPeer
                    val target=latestConversation
                    if(selected!=null&&current()){
                        val cursor=target.confirmed
                        val body=obj("peer" to selected)
                        if(cursor!=null)body.put("after_revision",cursor)
                        val incoming=(Api.callAt(revision,"message_sync",body) as JSONArray).objects()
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
    val me=snapshot?.optJSONObject("me");val people=snapshot?.optJSONArray("people")?.objects()?:emptyList();val friends=snapshot?.optJSONArray("friends")?.objects()?:emptyList();val selected=people.find {it.text("id")==peer};val calls=snapshot?.optJSONArray("calls")?.objects()?:emptyList()
    val ownedCall = CallRuntime.coordinator?.takeIf { it.session.isCurrent() && !it.closed }?.call
    val call = ownedCall ?: calls.firstOrNull {
        it.text("callee") == account && it.text("id") !in CallRuntime.dismissed &&
            CallPolicy.canRing(it.text("status"), it.text("created_at"))
    }
    LaunchedEffect(call?.text("id"), call?.text("status"), ownedCall != null) {
        if (call != null && ownedCall == null) {
            delay(CallPolicy.ringingRemaining(call.text("created_at")) + 100)
            if (account == Api.me && call.text("id") !in CallRuntime.dismissed) CallRuntime.dismissed += call.text("id")
        }
    }
    var expandedCall by remember(call?.text("id")) { mutableStateOf(true) }
    LaunchedEffect(activity.deepCall, call?.text("id")) {
        // A minimized owned call can be restored even before the network refresh.
        if (activity.deepCall != null && ownedCall?.text("id") == activity.deepCall) {
            expandedCall = true
            activity.deepCall = null
            activity.incomingAction = null
        }
    }
    LaunchedEffect(openedCall,call?.text("id")){if(openedCall!=null){if(call?.text("id")==openedCall)expandedCall=true;openedCall=null}}
    val callExpanded=call!=null&&expandedCall
    val updateControls = if (signedIn && !BuildConfig.DEBUG) key(authRevision) {
        rememberUpdates(
            activity, authRevision,
            inCall = call != null || pendingCall != null || CallRuntime.coordinator?.closed == false,
            showPrompt = modal.isEmpty() && peer == null && me != null,
        )
    } else null
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(call?.text("id"),callExpanded) { if(callExpanded) { keyboard?.hide();openDialog("") } }
    BackHandler(peer!=null&&!callExpanded){peer=null}
    // adjustResize may resize the root view instead of reporting an IME inset.
    // Measure the remaining space after either kind of keyboard adjustment.
    val chatVisible = signedIn && peer != null && !callExpanded
    val background = if (chatVisible) BroTalkColors.Chat else BroTalkColors.Background
    BoxWithConstraints(Modifier.fillMaxSize().then(if (chatVisible) Modifier.imePadding() else Modifier)) {
    val compactComposer = chatVisible && maxHeight < 240.dp
    val splitComposer = compactComposer && maxWidth >= 480.dp
    Scaffold(snackbarHost={SnackbarHost(snackbar)},containerColor=background,contentWindowInsets=WindowInsets.safeDrawing,topBar={if(signedIn&&!callExpanded&&!compactComposer)TopAppBar(title={Text(if(peer!=null)selected?.text("username")?:"Conversation" else "BroTalk",style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)},navigationIcon={if(peer!=null)ActionIcon("Back",Icons.AutoMirrored.Filled.ArrowBack){peer=null}},colors=TopAppBarDefaults.topAppBarColors(containerColor=panel),actions={
        if (peer != null) {
            if (call == null) {
                ActionIcon("Voice call", Icons.Default.Call) { requestCall("voice") }
                ActionIcon("Video call", Icons.Default.Videocam) { requestCall("video") }
            }
            var showOptions by remember(peer) { mutableStateOf(false) }
            Box {
                ActionIcon("Conversation options", Icons.Default.MoreVert) { showOptions = true }
                DropdownMenu(expanded = showOptions, onDismissRequest = { showOptions = false }) {
                    DropdownMenuItem(
                        text = { Text("Block friend", color = BroTalkColors.ErrorText) },
                        leadingIcon = { Icon(Icons.Default.Block, null, tint = BroTalkColors.ErrorText) },
                        onClick = {
                            showOptions = false
                            openDialog("block")
                        },
                    )
                }
            }
        } else {
            ActionIcon("Missed calls", Icons.Default.History) { openDialog("missed") }
            ActionIcon("Add friend", Icons.Default.PersonAdd) { openDialog("add") }
            if (me?.optBoolean("owner") == true) ActionIcon("Owner", Icons.Default.Shield) {
                openDialog("owner")
                users = emptyList()
                invites = emptyList()
                dialogRun {
                    val version = dialogGeneration
                    val loadedUsers = (Api.call("owner_users") as JSONArray).objects()
                    val loadedInvites = (Api.call("owner_invites") as JSONArray).objects()
                    if (version == dialogGeneration) {
                        users = loadedUsers
                        invites = loadedInvites
                    }
                }
            }
            ActionIcon("Settings", Icons.Default.Settings) { openDialog("settings") }
        }
    })}){padding->
        if(!signedIn){AuthScreen({authRevision=Api.sessionRevision;signedIn=true},{error=it});return@Scaffold}
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).then(if(callExpanded)Modifier else Modifier.imePadding())){
            if(!compactComposer && CallRuntime.notice.isNotEmpty())Text(CallRuntime.notice,color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp))
            if(!compactComposer && reconnecting)Text("Reconnecting…",color=BroTalkColors.Secondary,style=MaterialTheme.typography.bodySmall,modifier=Modifier.fillMaxWidth().background(BroTalkColors.Raised).padding(horizontal=16.dp,vertical=8.dp))
            // Keep the same call host mounted while switching between video and chat.
            if (call != null) key(call.text("id")) {
                CallHost(call, me?.text("id") ?: Api.me, people, activity, expandedCall,
                    { expandedCall = it }, { foregroundSync?.requestSnapshot() }, { error = it },
                    compactComposer = compactComposer, answerRequested = answerFromNotification == call.text("id"),
                    consumeAnswer = { answerFromNotification = null })
            }
            if(!callExpanded){
            if(peer!=null){
                val listState=key(account,peer){rememberLazyListState()}
                val friendName = selected?.text("username") ?: "Friend"
                // A landscape keyboard may leave less than one row for history. Keep the
                // newest failure beside the draft, with an explicit way back to the full list.
                var retryingId by remember(conversation) { mutableStateOf<String?>(null) }
                val compactFailure = if (splitComposer && conversation.replyTo.value == null) {
                    conversation.pending.firstOrNull { it.id == retryingId && it.sending }
                        ?: conversation.pending.lastOrNull { !it.sending }
                } else null
                fun retryPending(item: PendingMessage) {
                    val recipient = peer ?: return
                    conversation.retry(item.id)?.let {
                        retryingId = it.id
                        sendMessage(conversation, recipient, it)
                    }
                }
                val composerFocus = remember(conversation) { FocusRequester() }
                val reacting = remember(conversation) { mutableStateMapOf<String, Unit>() }
                var replyTo by conversation.replyTo
                val reply = conversation.quote(replyTo)
                var change by remember(conversation) { mutableStateOf<MessageChange?>(null) }
                change?.let { request ->
                    val current = messages.find { it.text("id") == request.id && !it.isDeleted && it.text("sender") == account }
                    val recipient = peer
                    if (current != null && recipient != null) {
                        MessageChangeDialog(request, current, onClose = { change = null }) { value ->
                            val body = obj("peer" to recipient, "id" to request.id, "revision" to request.revision)
                            if (!request.delete) body.put("body", value)
                            val action = if (request.delete) "message_delete" else "message_edit"
                            try {
                                val result = Api.callAt(Api.sessionRevision, action, body) as JSONObject
                                conversation.merge(listOf(result))
                            } finally {
                                syncSession()
                                refresh()
                            }
                        }
                    }
                }
                var loadedOnce by remember(account,peer){mutableStateOf(false)}
                LaunchedEffect(account,peer,messages.lastOrNull()?.text("id"),conversation.pending.size,compactFailure != null){
                    val lastVisible=listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?:0
                    val nearBottom=lastVisible>=listState.layoutInfo.totalItemsCount-3
                    val pendingRows = if (compactFailure == null) conversation.pending.size else 0
                    if((messages.isNotEmpty()||pendingRows > 0)&&(!loadedOnce||nearBottom)){
                        // Keyboard changes can start this effect during Scaffold measurement.
                        // Apply the scroll on the next layout pass instead of forcing a nested one.
                        listState.requestScrollToItem(messages.size + pendingRows)
                        loadedOnce=true
                    }
                }
                LaunchedEffect(account,peer,modal,callExpanded,conversation,activity.windowFocused){
                    if(modal.isNotEmpty()||callExpanded||!activity.windowFocused)return@LaunchedEffect
                    val selectedPeer=peer?:return@LaunchedEffect
                    val session=CallSession.capture()
                    activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
                        snapshotFlow {
                            listState.layoutInfo.visibleItemsInfo.mapNotNull {info->messages.find {it.text("id")==info.key && it.text("sender")==selectedPeer && !it.isDeleted}}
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
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState,contentPadding=PaddingValues(horizontal=16.dp,vertical=if (compactComposer) 4.dp else 20.dp)){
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
                        if (!compactComposer && (!more || messages.isEmpty())) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Avatar(friendName, 48)
                                Column(Modifier.weight(1f)) {
                                    Text(friendName, style = MaterialTheme.typography.titleLarge)
                                    Text("Direct message", color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    // Date labels live within message rows so history offsets and read keys stay stable.
                    val timeline = messages
                    itemsIndexed(timeline, key = { _, message -> message.text("id") }) { index, message ->
                        val name = if (message.text("sender") == account) me?.text("username") ?: "You"
                            else selected?.text("username") ?: "Friend"
                        ChatMessage(
                            timeline.getOrNull(index - 1), message, name, account, friendName,
                            quote = conversation.quote(message.text("reply_to")),
                            onReply = {
                                replyTo = message.text("id")
                                composerFocus.requestFocus()
                                keyboard?.show()
                            },
                            onChange = { change = it },
                            reacting = message.text("id") in reacting,
                            onReact = { emoji ->
                                val id = message.text("id")
                                val recipient = peer
                                if (recipient != null && !message.isDeleted && id !in reacting) {
                                    reacting[id] = Unit
                                    run {
                                        try {
                                            val body = obj("peer" to recipient, "id" to id, "emoji" to emoji)
                                            val result = Api.call("message_react", body) as JSONObject
                                            conversation.merge(listOf(result))
                                        } finally {
                                            reacting.remove(id)
                                            foregroundSync?.requestMessages()
                                        }
                                    }
                                }
                            },
                            onCopy = { text ->
                                clipboard.setText(AnnotatedString(text))
                                // Android 13+ already shows its own clipboard confirmation.
                                if (Build.VERSION.SDK_INT < 33) {
                                    Toast.makeText(context, "Message copied", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                    if (compactFailure == null) items(conversation.pending, key = { "pending:${it.id}" }) { item ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Avatar(me?.text("username") ?: "You", 32)
                            Column(Modifier.weight(1f)) {
                                conversation.quote(item.replyTo)?.let { QuotePreview(it, account, friendName) }
                                Text(item.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (item.sending) "Sending…" else item.error.ifBlank { "Couldn’t send" },
                                    color = if (item.sending) BroTalkColors.Muted else BroTalkColors.ErrorText,
                                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            if (!item.sending) TextButton(onClick = { retryPending(item) }) { Text("Retry") }
                        }
                    }
                }
                if(!compactComposer && selected?.text("typing_peer")==Api.me&&runCatching {Instant.parse(selected.text("typing_at")).toEpochMilli()>System.currentTimeMillis()-6000}.getOrDefault(false))Text("${selected.text("username")} is typing…",style=MaterialTheme.typography.bodySmall,color=BroTalkColors.Muted,modifier=Modifier.padding(horizontal=16.dp,vertical=4.dp))
                var lastTyping by remember(account, peer) { mutableLongStateOf(0) }
                HorizontalDivider(color = BroTalkColors.Border)
                if (reply != null && !splitComposer) {
                    QuotePreview(
                        reply, account, friendName,
                        Modifier.background(panel).padding(horizontal = 12.dp, vertical = if (compactComposer) 0.dp else 4.dp),
                        compact = compactComposer, onCancel = { replyTo = null },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().background(panel)
                        .padding(horizontal = 12.dp, vertical = if (compactComposer) 4.dp else 12.dp),
                    verticalAlignment = if (compactComposer) Alignment.CenterVertically else Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (splitComposer && reply != null) {
                        QuotePreview(reply, account, friendName, Modifier.fillMaxWidth(.38f),
                            compact = true, onCancel = { replyTo = null })
                    } else if (compactFailure != null) {
                        Row(
                            Modifier.fillMaxWidth(.43f).background(BroTalkColors.Raised, MaterialTheme.shapes.small),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f).clickable(onClickLabel = "Show failed messages") {
                                    keyboard?.hide()
                                }.padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                            ) {
                                Text(if (compactFailure.sending) "Sending…" else "Not sent",
                                    color = if (compactFailure.sending) BroTalkColors.Muted else BroTalkColors.ErrorText,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(compactFailure.body, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium, color = BroTalkColors.Text)
                            }
                            TextButton(
                                onClick = { retryPending(compactFailure) },
                                enabled = !compactFailure.sending,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("compact-retry"),
                            ) { Text("Retry", maxLines = 1) }
                        }
                    } else if (compactComposer) {
                        Text(
                            selected?.text("username") ?: "Friend",
                            modifier = Modifier.widthIn(max = 104.dp),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedTextField(
                        draft,
                        {
                            draft = it.take(4000)
                            if (System.currentTimeMillis() - lastTyping > 3000) {
                                lastTyping = System.currentTimeMillis()
                                val recipient = peer
                                run { Api.callAt(Api.sessionRevision, "typing", obj("peer" to recipient)) }
                            }
                        },
                        placeholder = { Text("Message ${selected?.text("username") ?: "friend"}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        label = if (compactFailure != null || (reply != null && splitComposer)) {
                            { Text(friendName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        } else null,
                        modifier = Modifier.weight(1f).focusRequester(composerFocus), maxLines = if (compactComposer) 1 else 5,
                        shape = MaterialTheme.shapes.small,
                    )
                    FilledIconButton(
                        onClick={peer?.let {selectedPeer->conversation.beginSend()?.let {sendMessage(conversation,selectedPeer,it)}}},
                        enabled=draft.isNotBlank() && (replyTo == null || reply?.deleted == false),
                        modifier=Modifier.size(56.dp),
                        shape=MaterialTheme.shapes.small,
                    ) { Icon(Icons.AutoMirrored.Filled.Send,"Send message",modifier=Modifier.size(24.dp)) }
                }
            }else{
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("Friends", "Requests").forEachIndexed { index, label ->
                        val active = pending == (index == 1)
                        FilterChip(
                            selected = active, onClick = { pending = index == 1 },
                            label = {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Text(label, color = if (active) BroTalkColors.Accent else BroTalkColors.Secondary)
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        )
                    }
                }
                val visible=friends.filter {it.text("status")==if(pending)"pending" else "accepted"}
                if(visible.isEmpty()) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(painterResource(R.drawable.ic_brotalk),null,tint=Color.Unspecified,modifier=Modifier.size(64.dp))
                        Text(
                            if (pending) "No friend requests" else "Add your first friend",
                            style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 16.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            if (pending) "Sent and received requests appear here" else "Find a friend by username to start chatting",
                            color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodyMedium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
                        )
                        Button(onClick={openDialog("add")},shape=MaterialTheme.shapes.small,modifier=Modifier.heightIn(min=48.dp)){Text("Add a friend")}
                    }
                } else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(horizontal=16.dp)) {
                    items(visible,key={it.text("id")}) { f ->
                        val other=if(f.text("requester")==Api.me)f.text("recipient")else f.text("requester")
                        val p=people.find {it.text("id")==other}
                        val name=p?.text("username")?:"Friend"
                        val incoming = f.text("recipient") == account
                        val openChat = if (pending) Modifier else Modifier.clickable(onClickLabel = "Message $name") { peer = other }
                        Row(
                            Modifier.fillMaxWidth().then(openChat).heightIn(min = 72.dp).padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Avatar(name)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val online = runCatching {
                                    Instant.parse(p?.text("last_seen")).toEpochMilli() > System.currentTimeMillis() - 90_000
                                }.getOrDefault(false)
                                Text(
                                    when {
                                        pending && incoming -> "Incoming request"
                                        pending -> "Request sent"
                                        online -> "Online"
                                        else -> "Offline"
                                    },
                                    color = if (!pending && online) BroTalkColors.Positive else BroTalkColors.Muted,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (pending) {
                                Row {
                                    if (incoming) ActionIcon("Accept request from $name", Icons.Default.Check) {
                                        run { Api.call("accept", obj("id" to f.text("id"))); refresh() }
                                    }
                                    val action = if (incoming) "Decline request from $name" else "Cancel request to $name"
                                    ActionIcon(action, Icons.Default.Close) {
                                        run { Api.call("remove", obj("id" to f.text("id"))); refresh() }
                                    }
                                }
                            } else {
                                val unread = snapshot?.optJSONObject("unread")?.optInt(other) ?: 0
                                if (unread > 0) UnreadCount(unread)
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 52.dp), color = BroTalkColors.Border)
                    }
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
            if (dialogError.isNotEmpty()) DialogError(dialogError)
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
    if (modal == "block") {
        val target = remember { peer }
        val targetName = remember { selected?.text("username") ?: "this friend" }
        LaunchedEffect(peer) { if (target != peer) openDialog("") }
        AlertDialog(
            onDismissRequest = { openDialog("") },
            title = { Text("Block $targetName?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("This ends your calls and removes the friendship")
                    if (dialogError.isNotEmpty()) DialogError(dialogError)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !dialogBusy && target != null && target == peer,
                    onClick = {
                        dialogRun {
                            Api.call("block", obj("peer" to target))
                            if (peer == target) peer = null
                            openDialog("")
                            refresh()
                        }
                    },
                ) { Text("Block", color = BroTalkColors.ErrorText) }
            },
            dismissButton = { TextButton(onClick = { openDialog("") }) { Text("Cancel") } },
        )
    }
    if (modal == "missed") {
        var missed by remember(account) { mutableStateOf<List<JSONObject>?>(null) }
        fun loadMissed() {
            val generation = dialogGeneration
            dialogRun {
                val result = (Api.call("missed_calls") as JSONArray).objects()
                if (generation == dialogGeneration) missed = result
            }
        }
        LaunchedEffect(account) { loadMissed() }
        MissedCallsDialog(
            calls = missed, friends = friends, busy = dialogBusy, error = dialogError,
            onRefresh = { loadMissed() }, onDismiss = { openDialog("") },
            onMessage = { caller -> openDialog(""); peer = caller },
        )
    }
    if (modal == "owner") {
        OwnerDialog(
            users = users, invites = invites, busy = dialogBusy, error = dialogError,
            dismiss = { openDialog("") }, copyCode = { clipboard.setText(AnnotatedString(it)) },
            execute = { block -> dialogRun(block) },
            updateUsers = { users = it }, updateInvites = { invites = it },
        )
    }
    if(modal=="settings"){
        var old by remember {mutableStateOf("")};var new by remember {mutableStateOf("")}
        var passwordAction by remember { mutableStateOf(false) }
        val passwordError = if (passwordAction) dialogError else ""
        val newPasswordError = passwordError.startsWith("Password must contain")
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
                        // Show the field and its error in the same lazy item.
                        settingsList.scrollToItem(when {
                            newPasswordError -> 6
                            passwordAction -> 5
                            else -> 1
                        })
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
                        if (!passwordAction && dialogError.isNotEmpty()) DialogError(dialogError, Modifier.bringIntoViewRequester(errorBringIntoView))
                    }
                    item("appearance") { AppearanceSettings() }
                    item("audio") {
                        Text("Audio", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))
                        NoiseSuppressionSwitch()
                        HorizontalDivider(color = BroTalkColors.Border, modifier = Modifier.padding(top = 16.dp))
                    }
                    item("password-heading") {
                        Text("Change password",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                    }
                    item("current-password") {
                        val invalid = passwordError.isNotEmpty() && !newPasswordError
                        Column(Modifier.fillMaxWidth().then(if (invalid) Modifier.bringIntoViewRequester(errorBringIntoView) else Modifier)) {
                            OutlinedTextField(
                                old, { old = it; if (invalid) dialogError = "" }, readOnly = dialogBusy,
                                label = { Text("Current password") }, singleLine = true,
                                isError = invalid,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (invalid) DialogError(passwordError)
                        }
                    }
                    item("new-password") {
                        Column(Modifier.fillMaxWidth().then(if (newPasswordError) Modifier.bringIntoViewRequester(errorBringIntoView) else Modifier)) {
                            OutlinedTextField(
                                new, { new = it; if (newPasswordError) dialogError = "" }, readOnly = dialogBusy,
                                label = { Text("New password") }, singleLine = true, isError = newPasswordError,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth().padding(top=12.dp),
                            )
                            if (newPasswordError) DialogError(passwordError)
                        }
                    }
                    item("change-password") {
                        OutlinedButton(
                            enabled = !dialogBusy && old.isNotEmpty() && new.isNotEmpty(),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
                            onClick = { passwordAction = true; dialogRun { Api.call("password", obj("current_password" to old, "password" to new)); openDialog("") } },
                        ) {
                            Text("Change password")
                        }
                    }
                    item("background") { BackgroundSettings(activity) }
                    if (updateControls != null) item("updates") { UpdateSettings(updateControls) }
                    item("blocks-heading") {
                        HorizontalDivider(color=BroTalkColors.Border,modifier=Modifier.padding(top=16.dp))
                        Text("Blocked users",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                    }
                    val blocks=snapshot?.optJSONArray("blocks")?:JSONArray()
                    items((0 until blocks.length()).map {blocks.getString(it)}) { id ->
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(snapshot?.optJSONArray("blocked_profiles")?.objects()?.find {it.text("id")==id}?.text("username")?:people.find {it.text("id")==id}?.text("username")?:"Blocked account",Modifier.weight(1f))
                            TextButton(enabled=!dialogBusy,onClick={passwordAction=false;dialogRun {Api.call("unblock",obj("peer" to id));refresh()}}) {
                                Text("Unblock")
                            }
                        }
                    }
                    item {
                        if(blocks.length()==0)Text("No blocked users",color=BroTalkColors.Muted,style=MaterialTheme.typography.bodyMedium)
                        HorizontalDivider(color=BroTalkColors.Border,modifier=Modifier.padding(top=24.dp,bottom=8.dp))
                        TextButton(enabled=!dialogBusy,onClick={passwordAction=false;dialogRun {CallRuntime.sessionEnded();Api.logout();Conversations.clear();signedIn=false;snapshot=null;peer=null;openDialog("")}}) {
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
