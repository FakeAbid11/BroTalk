package com.fakeabid11.brotalk

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Real Activity + foreground Service, deterministic network/media; no LiveKit or account needed. */
@RunWith(AndroidJUnit4::class)
class ReliabilityInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS,
    )
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val requests = CopyOnWriteArrayList<String>()
    private val ended = CopyOnWriteArrayList<String>()
    private val starts = AtomicInteger()
    private val stops = AtomicInteger()
    @Volatile private var promoted = false
    @Volatile private var remote: JSONObject? = null
    private var handler: (suspend (String, JSONObject) -> Any)? = null
    private inner class FakeMedia : OwnedCallMedia {
        var muted=false
        var camera=true
        var speaker=true
        override fun start(transport: String) { starts.incrementAndGet() }
        override fun update(call: JSONObject) {}
        override fun stop() { stops.incrementAndGet() }
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private fun capture(name: String) {
        compose.waitForIdle()
        captureDisplay(name)
    }
    private fun call(id: String = "11111111-1111-4111-8111-111111111111", status: String = "ringing") = obj(
        "id" to id, "caller" to "actor", "callee" to "friend", "status" to status,
        "kind" to "voice", "transport" to "direct", "created_at" to Instant.now().toString(),
    )
    private fun snapshot() = obj(
        "me" to obj("id" to "actor", "username" to "Alice", "owner" to true),
        "people" to JSONArray().put(obj("id" to "friend", "username" to "Bob")),
        "friends" to JSONArray().put(obj("id" to "friendship", "requester" to "actor", "recipient" to "friend", "status" to "accepted")),
        "calls" to JSONArray().also { array -> remote?.let {array.put(it)} },
        "blocks" to JSONArray().put("blocked"),
        "blocked_profiles" to JSONArray().put(obj("id" to "blocked", "username" to "Carol")),
        "unread" to obj("friend" to 3),
    )

    @Before fun prepare() = onMain {
        val normal=Configuration(context.resources.configuration).apply{fontScale=1f}
        @Suppress("DEPRECATION") context.resources.updateConfiguration(normal,context.resources.displayMetrics)
        context.getSharedPreferences("owned_call", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE).edit().clear().commit()
        Conversations.clear()
        CallRuntime.dismissed.clear()
        Api.setTestSession(obj("user" to obj("id" to "actor"), "access_token" to "", "expires_at" to 9_999_999_999L))
        Api.requestOverride = { action, body, _ ->
            requests += action
            handler?.invoke(action, body) ?: when(action) {
                "snapshot" -> snapshot()
                "message_sync", "messages", "owner_users", "owner_invites" -> JSONArray()
                "call_start" -> { assertTrue("Service must promote before network", promoted); call(body.text("id")).also {remote=it} }
                "call_accept" -> {assertTrue("Accept must promote before network",promoted);JSONObject(remote!!.toString()).put("status","active").also {remote=it}}
                "call_heartbeat" -> remote ?: call(status="ended")
                "call_end" -> { ended += body.text("id");if(remote?.text("id")==body.text("id"))remote=null;JSONObject() }
                else -> JSONObject()
            }
        }
        CallRuntime.foregroundObserver = { promoted=true }
        CallRuntime.mediaFactory = { _, _, _ -> FakeMedia() }
    }

    @After fun cleanup() {
        onMain { CallRuntime.coordinator?.end() }
        compose.waitUntil(5_000) { CallRuntime.coordinator == null }
        scenario?.close()
        onMain {
            Api.requestOverride=null;Api.authOverride=null;CallRuntime.mediaFactory=null
            CallRuntime.foregroundObserver=null;CallPermissions.override=null
            CallRuntime.error="";CallRuntime.notice="";CallRuntime.dismissed.clear();CallAlerts.clear();Api.setTestSession(null)
            context.getSharedPreferences("owned_call",Context.MODE_PRIVATE).edit().clear().commit()
            Conversations.clear()
        }
    }

    private fun launch(peer: Boolean = false) {
        scenario=ActivityScenario.launch(Intent(context, MainActivity::class.java).apply {if(peer)putExtra("peer","friend")})
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(if(peer)"Voice call" else "Settings").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun appearanceSwitchesImmediatelyAndSurvivesRecreation() {
        launch()
        val settings = compose.onNodeWithContentDescription("Settings")
        settings.performClick()
        val dark = compose.onNodeWithText("Dark")
        val onyx = compose.onNodeWithText("Onyx")
        dark.assertIsSelected()
        capture("appearance-dark")
        onyx.performClick().assertIsSelected()
        dark.assertIsNotSelected()
        capture("appearance-onyx")
        compose.onNodeWithText("Done").performClick()
        scenario!!.recreate()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Bob").fetchSemanticsNodes().isNotEmpty() }
        capture("onyx-friends")
        settings.performClick()
        onyx.assertIsSelected()
        dark.performClick().assertIsSelected()
        onyx.assertIsNotSelected()
        assertEquals("Dark", context.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE).getString("theme", null))
    }

    @Test fun openAnUnreadConversationFromFriends() {
        val first = Instant.parse("2026-12-27T18:10:00Z")
        val thread = JSONArray()
        fun message(sender: String, seconds: Long, text: String) {
            thread.put(obj(
                "id" to "message-$seconds", "sender" to sender,
                "recipient" to if (sender == "friend") "actor" else "friend",
                "body" to text, "created_at" to first.plusSeconds(seconds).toString(),
                "revision" to thread.length() + 1, "sync_revision" to 4,
            ))
        }
        message("friend", 0, "Are you free for a call after dinner?")
        message("actor", 70, "Yes, around eight works for me")
        message("friend", 120, "Great, I found the photos from our trip")
        message("friend", 150, "I’ll share my screen")
        handler = { action, body ->
            when (action) {
                "snapshot" -> snapshot().apply {
                    getJSONArray("people").getJSONObject(0).put("last_seen", Instant.now().toString())
                    getJSONArray("people").put(obj("id" to "nadia", "username" to "Nadia"))
                    getJSONArray("friends").put(obj(
                        "id" to "second", "requester" to "nadia", "recipient" to "actor", "status" to "accepted",
                    ))
                }
                "message_sync" -> if (body.has("after_revision")) JSONArray() else thread
                else -> JSONObject()
            }
        }
        launch()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Nadia").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Bob").assertIsDisplayed()
        compose.onNodeWithContentDescription("3 unread messages", useUnmergedTree = true).assertIsDisplayed()
        capture("friends")
        compose.onNodeWithText("Bob").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("I’ll share my screen").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("I’ll share my screen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsNotEnabled()
        capture("conversation")
        compose.onNodeWithText("Block friend").assertDoesNotExist()
        compose.onNodeWithContentDescription("Conversation options").performClick()
        compose.onNodeWithText("Block friend").performClick()
        compose.onNodeWithText("Block Bob?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertFalse("Opening and dismissing the confirmation must not block a friend", "block" in requests)
        compose.onNodeWithContentDescription("Voice call").assertIsDisplayed()
    }

    @Test fun copyMessageAndToggleReactionsOnLocalPreview() {
        val text = "Trip notes https://example.org/photos/Weekend-trip"
        val initial = obj(
            "id" to "photo", "sender" to "friend", "body" to text, "revision" to 1, "sync_revision" to 1,
            "created_at" to "2026-12-27T18:10:00Z",
        )
        var mine = ""
        val updates = CopyOnWriteArrayList<String>()
        handler = { action, body ->
            when (action) {
                "snapshot" -> snapshot()
                "message_sync" -> if (body.has("after_revision")) JSONArray() else JSONArray().put(initial)
                "message_react" -> {
                    assertEquals("friend", body.text("peer"))
                    assertEquals("photo", body.text("id"))
                    val emoji = body.getString("emoji")
                    updates += emoji
                    mine = if (mine == emoji) "" else emoji
                    val reactions = JSONArray().put(obj("user_id" to "friend", "emoji" to "❤️"))
                    if (mine.isNotEmpty()) reactions.put(obj("user_id" to "actor", "emoji" to mine))
                    JSONObject(initial.toString()).put("revision", 1 + updates.size).put("reactions", reactions)
                }
                else -> JSONObject()
            }
        }
        launch(peer = true)
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("https://example.org", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("photos / Weekend trip", useUnmergedTree = true).assertIsDisplayed()
        // Tap the text itself. The middle of the merged row can be the external link.
        val messageBody = compose.onNodeWithText(text, useUnmergedTree = true)
        messageBody.performTouchInput { click() }
        compose.onNodeWithContentDescription("React with ❤️").assertIsDisplayed()
        capture("reaction-picker")
        compose.onNodeWithContentDescription("React with ❤️").performClick()
        compose.onNodeWithContentDescription("Remove ❤️ reaction, 2 total").assertIsDisplayed()
        capture("link-preview-and-reactions")
        messageBody.performTouchInput { click() }
        compose.onNodeWithContentDescription("React with 🔥").performClick()
        compose.onNodeWithContentDescription("Remove 🔥 reaction, 1 total").performClick()
        compose.onNodeWithContentDescription("React with ❤️, 1 total").assertIsDisplayed()
        compose.onNodeWithContentDescription("Remove 🔥 reaction, 1 total").assertDoesNotExist()
        assertEquals(listOf("❤️", "🔥", "🔥"), updates.toList())
        messageBody.performTouchInput { click() }
        compose.onNodeWithText("Copy message").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Copy message").fetchSemanticsNodes().isEmpty() }
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)!!
        compose.waitUntil(5_000) { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == text }
    }

    @Test fun missedCallsLoadOnDemandAndOpenChatWithoutCalling() {
        context.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE).edit().putString("theme", "Onyx").commit()
        val attempts = AtomicInteger()
        handler = { action, _ ->
            when (action) {
                "snapshot" -> snapshot()
                "message_sync" -> JSONArray()
                "missed_calls" -> when (attempts.incrementAndGet()) {
                    1 -> throw IllegalStateException("History unavailable")
                    2 -> JSONArray()
                    else -> JSONArray().put(obj(
                        "id" to "missed", "caller" to "friend", "username" to "Bob",
                        "kind" to "video", "created_at" to "2026-12-27T18:10:00Z",
                    ))
                }
                else -> JSONObject()
            }
        }
        launch()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Bob").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, attempts.get())
        compose.onNodeWithContentDescription("Missed calls").performClick()
        compose.onNodeWithText("History unavailable").assertIsDisplayed()
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithText("No missed calls").assertIsDisplayed()
        compose.onNodeWithText("Refresh").performClick()
        compose.onNodeWithText("Video call").assertIsDisplayed()
        capture("onyx-missed-calls")
        compose.onNodeWithContentDescription("Message Bob").performClick()
        compose.onNodeWithContentDescription("Voice call").assertIsDisplayed()
        compose.onNodeWithText("Missed calls").assertDoesNotExist()
        assertFalse("call_start" in requests)
    }

    @Test fun replyAndEditThenDeleteWithConfirmation() {
        context.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE).edit().putString("theme", "Onyx").commit()
        val original = obj(
            "id" to "first", "sender" to "friend", "body" to "Which day?",
            "created_at" to "2026-12-27T18:10:00Z", "revision" to 1, "sync_revision" to 1,
        )
        var answer = JSONObject()
        handler = { action, body ->
            when (action) {
                "snapshot" -> snapshot()
                "message_sync" -> if (body.has("after_revision")) JSONArray() else JSONArray().put(original)
                "send" -> {
                    assertEquals("first", body.getString("reply_to"))
                    answer = obj(
                        "id" to body.getString("id"), "sender" to "actor", "body" to body.getString("body"),
                        "reply_to" to "first", "reply" to original,
                        "created_at" to "2026-12-27T18:10:20Z", "revision" to 2,
                    )
                    answer
                }
                "message_edit", "message_delete" -> {
                    assertEquals("friend", body.getString("peer"))
                    assertEquals(answer.getString("id"), body.getString("id"))
                    assertEquals(answer.getInt("revision"), body.getInt("revision"))
                    answer = JSONObject(answer.toString()).apply {
                        if (action == "message_edit") {
                            put("revision", 3).put("edited_at", "now").put("body", body.getString("body"))
                        } else {
                            put("revision", 4).put("deleted_at", "now").put("body", "Message deleted")
                        }
                    }
                    answer
                }
                else -> JSONObject()
            }
        }
        launch(peer = true)
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Which day?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Which day?").performTouchInput { longClick() }
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithText("Delete").assertDoesNotExist()
        compose.onNodeWithText("Reply").performClick()
        compose.onNodeWithContentDescription("Cancel reply").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("Monday")
        capture("onyx-reply")
        compose.onNodeWithContentDescription("Send message").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Monday").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction()).performTextReplacement("My draft")
        compose.onNodeWithText("Monday").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Tuesday")
        capture("onyx-edit")
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Edited").assertExists()
        compose.onNodeWithText("My draft").assertExists()
        compose.onNodeWithText("Tuesday").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete message?").assertIsDisplayed()
        capture("onyx-delete")
        assertFalse("message_delete" in requests)
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Message deleted").assertExists()
        compose.onNodeWithText("Tuesday").assertDoesNotExist()
        compose.onNodeWithText("My draft").assertExists()
    }

    @Test fun realServicePromotesBeforeNetworkKeepsRingingClosedAndSurvivesRecreation() {
        launch(peer=true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000) { CallRuntime.coordinator?.call != null }
        assertEquals(0, starts.get())
        val original=CallRuntime.coordinator
        scenario!!.recreate()
        assertSame(original, CallRuntime.coordinator)
        assertEquals(0, stops.get())
        scenario!!.moveToState(Lifecycle.State.CREATED)
        remote=call(remote!!.text("id"),"active")
        compose.waitUntil(7_000) {starts.get()==1}
        assertSame(original,CallRuntime.coordinator)
        val media=CallRuntime.coordinator!!.media as FakeMedia
        onMain {media.muted=true;media.camera=false;media.speaker=false}
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        scenario!!.recreate()
        assertSame(media,CallRuntime.coordinator!!.media)
        assertTrue(media.muted)
        assertFalse(media.camera)
        assertFalse(media.speaker)
        assertEquals(1,starts.get())
        assertEquals(0,stops.get())
        onMain {CallRuntime.coordinator!!.end()}
        compose.waitUntil(5_000) {stops.get()==1}
    }

    @Test fun callServiceSurvivesTaskRemovalAndEndsFromTheOngoingNotification() {
        launch(peer = true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000) { remote != null }
        val id = remote!!.text("id")
        remote = call(id, "active")
        compose.waitUntil(7_000) { starts.get() == 1 }
        val owner = CallRuntime.coordinator!!
        val tasks = context.getSystemService(ActivityManager::class.java)
        var taskId = -1
        scenario!!.onActivity { activity ->
            taskId = activity.taskId
            activity.finishAndRemoveTask()
        }
        compose.waitUntil(5_000) { tasks.appTasks.none { it.taskInfo.taskId == taskId } }
        scenario!!.close()
        scenario = null
        assertSame(owner, CallRuntime.coordinator)
        assertEquals(0, stops.get())
        val manager = context.getSystemService(NotificationManager::class.java)
        fun ongoing() = manager.activeNotifications.firstOrNull { it.id == 10 }?.notification
        compose.waitUntil(5_000) { ongoing()?.actions?.isNotEmpty() == true }
        val notification = requireNotNull(ongoing())
        assertNotNull(notification.contentIntent)
        assertEquals(Notification.CallStyle::class.java.name, notification.extras.getString(Notification.EXTRA_TEMPLATE))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        // FakeMedia has no microphone, so CallStyle supplies only its localized hang-up action.
        notification.actions.single().actionIntent.send()
        compose.waitUntil(5_000) { stops.get() == 1 && id in ended && ongoing() == null }
        assertEquals(1, starts.get())
    }

    @Test fun offlineOutgoingRingExpiresWithoutASuccessfulSnapshot() {
        handler = { action, body -> when (action) {
            "call_start" -> call(body.text("id")).put("created_at", Instant.now().minusSeconds(44).toString()).also { remote = it }
            "snapshot" -> if (remote == null) snapshot() else throw java.io.IOException("Offline")
            "call_end" -> { ended += body.text("id"); JSONObject() }
            "message_sync", "messages" -> JSONArray()
            else -> JSONObject()
        } }
        launch(peer = true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000) { remote != null }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil(9_000) { CallRuntime.coordinator == null && remote!!.text("id") in ended }
        assertEquals(0, starts.get())
        val manager = context.getSystemService(NotificationManager::class.java)
        compose.waitUntil(5_000) { manager.activeNotifications.none { it.id == 10 } }
    }

    @Test fun projectionDoesNotDuplicateOrFreezeTheCallControls() {
        val state = CallNotificationState(CallSession.capture(), "call", "active", MicrophoneState.Muted, true, false)
        val muted = callNotification(context, state)
        val live = callNotification(context, state.copy(microphone = MicrophoneState.Live))
        assertTrue(muted.actions.any { it.title.toString() == "Unmute" })
        assertTrue(live.actions.any { it.title.toString() == "Mute" })
        assertFalse(live.actions.any { it.title.toString() == "Unmute" })
        val projection = projectionNotification(context)
        assertTrue(projection.actions.isNullOrEmpty())
        assertFalse(projection.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("microphone", true))
    }

    @Test fun notificationAnswerRequiresAFreshRingAndCannotReplayAfterRecreation() {
        remote = call().put("caller", "friend").put("callee", "actor")
        val session = Api.sessionSnapshot()
        val answer = Intent("ANSWER").setClassName(context, "${context.packageName}.IncomingCallAction")
            .putExtra("actor", "actor").putExtra("login_generation", session.loginGeneration)
            .putExtra("call_id", remote!!.text("id"))
        scenario = ActivityScenario.launch(answer)
        compose.waitUntil(8_000) { starts.get() == 1 }
        scenario!!.recreate()
        compose.waitForIdle()
        assertEquals(1, requests.count { it == "call_accept" })
    }

    @Test fun expiredNotificationCannotAnswerOrReopenACall() {
        remote = call().put("caller", "friend").put("callee", "actor").put("created_at", Instant.now().minusSeconds(90).toString())
        val answer = Intent("ANSWER").setClassName(context, "${context.packageName}.IncomingCallAction")
            .putExtra("actor", "actor").putExtra("login_generation", Api.sessionSnapshot().loginGeneration)
            .putExtra("call_id", remote!!.text("id"))
        scenario = ActivityScenario.launch(answer)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Bob").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Accept").assertDoesNotExist()
        assertFalse("call_accept" in requests)
        assertEquals(0, starts.get())
    }

    @Test fun notificationDeclineDoesNotTerminateAnAnswerOnAnotherDevice() {
        val ringing = call().put("caller", "friend").put("callee", "actor")
        remote = ringing
        handler = { action, _ -> when (action) {
            "snapshot" -> snapshot()
            "call_decline" -> {
                remote = JSONObject(ringing.toString()).put("status", "active")
                throw IllegalStateException("Call already accepted")
            }
            else -> JSONObject()
        } }
        val decline = Intent("DECLINE").setClassName(context, "${context.packageName}.IncomingCallAction")
            .putExtra("actor", "actor").putExtra("login_generation", Api.sessionSnapshot().loginGeneration)
            .putExtra("call_id", ringing.text("id"))
        scenario = ActivityScenario.launch(decline)
        compose.waitUntil(9_000) { ringing.text("id") in CallRuntime.dismissed }
        assertEquals(1, requests.count { it == "call_decline" })
        assertFalse("call_end" in requests)
        assertEquals(0, starts.get())
    }

    @Test fun backgroundNotificationSettingsAreReachable() {
        launch()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithTag("settings-content").performScrollToNode(hasText("Notification settings"))
        compose.onNodeWithText("Notification settings").assertIsDisplayed().assertHasClickAction()
        capture("background-settings")
    }

    @Test fun endingReleasesMediaWhileServerRequestIsHung() {
        launch(peer=true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000){remote!=null}
        remote=call(remote!!.text("id"),"active")
        compose.waitUntil(7_000){starts.get()==1}
        handler={action,_->if(action=="call_end")awaitCancellation() else snapshot()}
        onMain {CallRuntime.coordinator!!.end()}
        compose.waitUntil(2_000){stops.get()==1&&CallRuntime.coordinator==null}
        compose.onNodeWithText("Call ended").assertIsDisplayed()
    }

    @Test fun deniedPermissionResultNeverStartsServiceOrNetwork() {
        launch(peer=true)
        onMain {CallPermissions.override={false}}
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Microphone permission is required for calls").fetchSemanticsNodes().isNotEmpty()}
        assertFalse(promoted)
        assertFalse(requests.contains("call_start"))
        assertEquals(0,starts.get())
    }

    @Test fun incomingAcceptPromotesServiceBeforeNetworkAndStartsMediaOnce() {
        remote=call().put("caller","friend").put("callee","actor")
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
        compose.waitUntil(5_000){compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(0,starts.get())
        compose.onNodeWithText("Accept").performClick()
        compose.waitUntil(5_000){starts.get()==1}
        assertTrue(promoted)
        assertEquals(1,requests.count {it=="call_accept"})
        scenario!!.recreate()
        assertEquals(1,starts.get())
        assertEquals(0,stops.get())
    }

    @Test fun audioSettingsPersistAndControlTheSameFilterWhileTheCallIsMinimized() {
        // Use the real microphone controller and filter preference without opening devices
        // or joining a network. The service still owns and closes the actual engine.
        val preferences = context.audioPreferences
        val original = preferences.noiseSuppression.value
        onMain {
            preferences.setNoiseSuppression(true)
            CallRuntime.mediaFactory = { app, call, session ->
                object : OwnedCallMedia {
                    override val engine = CallEngine(app, call.text("id"), false, false, session) {}
                    override fun start(transport: String) {}
                    override fun update(call: JSONObject) {}
                    override fun stop() = engine.stop()
                }
            }
        }
        val switch = compose.onNodeWithText("AI noise suppression")
        try {
            remote = call().put("caller", "friend").put("callee", "actor")
            scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java))
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty() }
            switch.assertDoesNotExist()
            capture("incoming")
            compose.onNodeWithText("Accept").performClick()
            compose.waitUntil(5_000) { CallRuntime.coordinator?.media?.engine != null }
            val engine = CallRuntime.coordinator!!.media!!.engine!!
            switch.assertIsDisplayed().assertIsOn()
            compose.onNodeWithText("Starting…").assertExists()
            onMain { engine.toggleMute() }
            compose.onNodeWithText("Ready when you unmute").assertIsDisplayed()
            capture("call-noise-suppression")
            compose.onNodeWithContentDescription("End call").assertIsDisplayed()
            compose.onNodeWithContentDescription("Share screen").performClick()
            compose.onNodeWithText("Share your screen").assertIsDisplayed()
            compose.onNodeWithText("720p").performScrollTo().performClick()
            compose.onNodeWithText("720p").assertIsSelected()
            compose.onNodeWithText("60 FPS").performScrollTo().performClick()
            compose.onNodeWithText("60 FPS").assertIsSelected()
            compose.onNodeWithText("Start sharing").performScrollTo().assertIsDisplayed()
            capture("share-options")
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Start sharing").fetchSemanticsNodes().isEmpty() }
            assertTrue(engine.muted)
            // Recreate the Activity while waiting for consent, without opening a real projection.
            lateinit var selection: String
            onMain { selection = engine.screenShare.choose(720, 60, true)!! }
            scenario!!.recreate()
            assertSame(engine, CallRuntime.coordinator?.media?.engine)
            compose.onNodeWithContentDescription("Share screen").assertIsNotEnabled()
            onMain { engine.screenShare.cancel(selection) }
            compose.onNodeWithContentDescription("Share screen").assertIsEnabled()
            compose.onNodeWithContentDescription("Share screen").performClick()
            compose.onNodeWithText("720p").performScrollTo().assertIsSelected()
            compose.onNodeWithText("60 FPS").performScrollTo().assertIsSelected()
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Start sharing").fetchSemanticsNodes().isEmpty() }
            val display = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(8_000) { display.displayWidth > display.displayHeight }
            compose.onNodeWithContentDescription("End call").assertIsDisplayed()
            compose.onNodeWithContentDescription("Share screen").assertIsDisplayed()
            switch.assertIsDisplayed().assertIsOn()
            capture("call-landscape")
            scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            compose.waitUntil(8_000) { display.displayWidth < display.displayHeight }
            compose.waitForIdle()
            switch.performClick().assertIsOff()
            compose.waitUntil(5_000) { engine.noiseSuppressionStatus == NoiseSuppressionStatus.Disabled }
            assertTrue(engine.muted)
            assertFalse(AudioPreferences(context).noiseSuppression.value)

            compose.onNodeWithContentDescription("Minimize call").performClick()
            compose.onNodeWithText("Return to call · Bob").assertIsDisplayed()
            capture("call-minimized")
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.onNodeWithText("Audio").assertIsDisplayed()
            switch.assertIsDisplayed().assertIsOff().performClick().assertIsOn()
            compose.waitUntil(5_000) { engine.noiseSuppressionStatus == NoiseSuppressionStatus.Starting }
            assertTrue(engine.muted)
            assertTrue(AudioPreferences(context).noiseSuppression.value)
            capture("settings-audio")
            compose.onNodeWithText("Onyx").performClick().assertIsSelected()
            compose.onNodeWithText("Done").performClick()
            compose.onNodeWithText("Return to call · Bob").performClick()
            switch.assertIsOn()
            compose.onNodeWithText("Ready when you unmute").assertIsDisplayed()
            capture("onyx-call")
            compose.onNodeWithContentDescription("Share screen").performClick()
            compose.onNodeWithText("Start sharing").performScrollTo().assertIsDisplayed()
            capture("onyx-share-options")
            display.pressBack()
            compose.waitUntil(8_000) { compose.onAllNodesWithText("Start sharing").fetchSemanticsNodes().isEmpty() }

            onMain { CallRuntime.coordinator!!.end() }
            compose.waitUntil(5_000) { CallRuntime.coordinator == null }
            compose.onNodeWithContentDescription("Settings").performClick()
            switch.assertIsOn().performClick().assertIsOff()
            assertFalse(AudioPreferences(context).noiseSuppression.value)
            scenario!!.recreate()
            compose.onNodeWithContentDescription("Settings").performClick()
            switch.assertIsOff()
        } finally {
            onMain { preferences.setNoiseSuppression(original) }
        }
    }

    @Test fun unansweredAfterTemporaryNetworkErrorCanBeAcceptedAgain() {
        remote = call().put("caller", "friend").put("callee", "actor")
        val id = remote!!.text("id")
        handler = { action, _ ->
            when (action) {
                "call_accept" -> throw java.io.IOException("Connection interrupted")
                "snapshot" -> snapshot()
                else -> JSONObject()
            }
        }
        scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Accept").performClick()
        compose.waitUntil(5_000) { "call_accept" in requests && CallRuntime.coordinator == null }
        assertFalse(id in CallRuntime.dismissed)
        assertFalse("call_end" in requests)
        assertEquals(0, starts.get())
        onMain { handler = null }
        // The transient network error snackbar may cover the bottom controls.
        compose.onNodeWithText("Accept").assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitUntil(5_000) { starts.get() == 1 }
        assertEquals(2, requests.count { it == "call_accept" })
        assertEquals("active", remote!!.text("status"))
    }

    @Test fun notificationEndBeforeStartCommitsClosesTheLateCall() {
        val allowStart = CompletableDeferred<Unit>()
        handler = { action, body ->
            when (action) {
                "call_start" -> {
                    allowStart.await()
                    call(body.text("id")).also { remote = it }
                }
                "call_end" -> {
                    if (remote?.text("id") == body.text("id")) remote = null
                    ended += body.text("id")
                    JSONObject()
                }
                "snapshot" -> snapshot()
                "message_sync", "messages" -> JSONArray()
                else -> JSONObject()
            }
        }
        launch(peer = true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000) { "call_start" in requests }
        val owner = CallRuntime.coordinator!!
        val id = owner.ownedId
        onMain {
            context.startService(Intent(context, CallService::class.java).setAction("END")
                .putExtra("actor", "actor").putExtra("revision", owner.session.revision).putExtra("call_id", id))
        }
        compose.waitUntil(5_000) { ended.size == 1 && CallRuntime.coordinator == null }
        assertTrue(CallRuntime.markers(context).all().any { it.id == id })
        allowStart.complete(Unit)
        compose.waitUntil(5_000) { ended.size == 2 && CallRuntime.markers(context).all().none { it.id == id } }
        assertEquals(listOf(id, id), ended.toList())
        assertNull(remote)
        assertEquals(0, starts.get())
    }

    @Test fun competingDeviceAcceptanceDoesNotEndTheAcceptedCall() {
        remote=call().put("caller","friend").put("callee","actor")
        val id=remote!!.text("id")
        handler={action,body->when(action){
            "call_accept" -> {remote=call(id,"active").put("caller","friend").put("callee","actor");throw IllegalStateException("Call expired")}
            "call_end" -> {ended+=body.text("id");JSONObject()}
            "snapshot" -> snapshot()
            else -> JSONObject()
        }}
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
        compose.waitUntil(5_000){compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Accept").performClick()
        compose.waitUntil(5_000){requests.contains("call_accept")}
        compose.waitUntil(5_000){id in CallRuntime.dismissed}
        assertEquals("active",remote!!.text("status"))
        assertTrue("A rejected acceptance must not end the call accepted on another device",ended.isEmpty())
        assertFalse(CallRuntime.markers(context).all().any {it.id==id})
        assertEquals(0,starts.get())
    }

    @Test fun rejectedCallStartClearsItsCleanupMarker() {
        handler={action,body->when(action){
            "call_start" -> throw IllegalStateException("One of you is already in a call")
            "call_end" -> {ended+=body.text("id");JSONObject()}
            else -> snapshot()
        }}
        launch(peer=true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000){CallRuntime.coordinator==null&&ended.isNotEmpty()}
        compose.waitUntil(5_000){CallRuntime.markers(context).all().isEmpty()}
        assertEquals(1,ended.size)
    }

    @Test fun partialMediaStartupFailureStopsCaptureAndClosesOwner() {
        assertMediaFailureClosesOwner(failOnUpdate=false)
    }

    @Test fun mediaUpdateFailureStopsCaptureAndClosesOwner() {
        assertMediaFailureClosesOwner(failOnUpdate=true)
    }

    private fun assertMediaFailureClosesOwner(failOnUpdate: Boolean) {
        remote=call().put("caller","friend").put("callee","actor")
        val id=remote!!.text("id")
        onMain {CallRuntime.mediaFactory={_,_,_->object:OwnedCallMedia {
            override fun start(transport: String) {
                starts.incrementAndGet()
                if(!failOnUpdate)throw IllegalStateException("Media startup failed")
            }
            override fun update(call: JSONObject) {
                if(failOnUpdate)throw IllegalStateException("Media update failed")
            }
            override fun stop() {stops.incrementAndGet()}
        }}}
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
        compose.waitUntil(5_000){compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Accept").performClick()
        compose.waitUntil(5_000){stops.get()==1&&CallRuntime.coordinator==null&&ended.contains(id)}
        assertEquals(1,starts.get())
        assertEquals(listOf(id),ended.toList())
    }

    @Test fun endDuringPendingAcceptanceClosesOwnerAndDuplicateAcceptCannotCapture() {
        val answer=CompletableDeferred<Unit>()
        val returned=AtomicInteger()
        remote=call().put("caller","friend").put("callee","actor")
        val id=remote!!.text("id")
        handler={action,body->when(action){
            "call_accept" -> {answer.await();returned.incrementAndGet();call(id,"active").put("caller","friend").put("callee","actor")}
            "call_end" -> {ended+=body.text("id");JSONObject()}
            "snapshot" -> snapshot()
            "message_sync", "messages" -> JSONArray()
            else -> JSONObject()
        }}
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
        compose.waitUntil(5_000){compose.onAllNodesWithText("Accept").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Accept").performClick()
        compose.waitUntil(5_000){CallRuntime.coordinator?.ownedId==id}
        onMain {CallRuntime.request(context,CallSession.capture(),"call_accept",obj("id" to id,"kind" to "voice"))}
        compose.waitForIdle()
        assertEquals(1,requests.count {it=="call_accept"})
        onMain {CallRuntime.end(context,id)}
        compose.waitUntil(5_000){CallRuntime.coordinator==null}
        answer.complete(Unit)
        compose.waitUntil(5_000){returned.get()==1}
        compose.waitForIdle()
        assertEquals(0,starts.get())
        assertEquals(listOf(id),ended.toList())
    }

    @Test fun logoutInvalidatesImmediatelyAndCleansExactOldOwnedIds() {
        val finishEnd=CompletableDeferred<Unit>()
        val oldRevisions=CopyOnWriteArrayList<Long>()
        var oldRevision=0L
        onMain {
            oldRevision=Api.sessionRevision
            CallRuntime.marker(context,CallSession.capture(),"owned-old")
            CallRuntime.marker(context,CallSession("another",99),"another-account")
            Api.requestOverride={action,body,revision->
                when(action){
                    "call_end"->{oldRevisions+=revision;assertEquals("owned-old",body.text("id"));finishEnd.await();JSONObject()}
                    "logout"->{oldRevisions+=revision;JSONObject()}
                    else->JSONObject()
                }
            }
            runBlocking {Api.logout()}
            assertNull(Api.session)
            Api.setTestSession(obj("user" to obj("id" to "new-login"),"access_token" to "","expires_at" to 9_999_999_999L))
        }
        compose.waitUntil(5_000){oldRevisions.isNotEmpty()}
        assertEquals("new-login",Api.me)
        finishEnd.complete(Unit)
        compose.waitUntil(5_000){oldRevisions.size==2}
        assertTrue(oldRevisions.all {it==oldRevision})
        assertEquals(listOf(OwnedCallMarker("another","another-account")),CallRuntime.markers(context).all())
    }

    @Test fun accountChangeDuringPermissionResultCannotStartCall() {
        launch(peer=true)
        onMain {CallPermissions.override={
            Api.setTestSession(obj("user" to obj("id" to "other"),"access_token" to "","expires_at" to 9_999_999_999L))
            true
        }}
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000){Api.me=="other"}
        assertFalse(promoted)
        assertFalse(requests.contains("call_start"))
    }

    @Test fun pendingAuthenticationFreezesModeAndUsesSubmittedValues() {
        val finish=CompletableDeferred<Unit>()
        val submitted=CopyOnWriteArrayList<String>()
        onMain {
            Api.setTestSession(null)
            Api.authOverride={mode,user,password,_->
                submitted+=listOf(mode,user,password)
                finish.await()
                throw IllegalStateException("Sign in failed")
            }
        }
        scenario=ActivityScenario.launch(Intent(context,MainActivity::class.java))
        compose.onNodeWithText("Username").assertIsDisplayed()
        capture("login")
        compose.onNodeWithText("Have an invitation? Create account").performScrollTo().performClick()
        compose.onNodeWithText("Invitation code").performScrollTo().assertIsDisplayed()
        capture("registration")
        compose.onNodeWithText("Back to log in").performScrollTo().performClick()
        compose.onNodeWithText("Username").performTextInput("Alice")
        compose.onNodeWithText("Password").performTextInput("secret")
        compose.onAllNodesWithText("Log in").onLast().performScrollTo().performClick()
        compose.waitUntil(5_000){submitted.isNotEmpty()}
        compose.onNodeWithText("Have an invitation? Create account").assertIsNotEnabled()
        compose.onNodeWithText("Forgot password?").assertIsNotEnabled()
        compose.onNodeWithText("Owner setup").assertIsNotEnabled()
        compose.onNodeWithText("Username").performTextReplacement("Edited")
        assertEquals(listOf("login","Alice","secret"),submitted.toList())
        finish.complete(Unit)
        compose.waitUntil(5_000){compose.onAllNodesWithText("Sign in failed").fetchSemanticsNodes().isNotEmpty()}
    }

    @Test fun transientReadFailureRetriesWithoutScrolling() {
        val attempts=AtomicInteger()
        handler={action,body->when(action){
            "message_sync" -> if(body.has("after_revision"))JSONArray() else JSONArray().put(obj("id" to "incoming","revision" to 1,"sync_revision" to 1,"sender" to "friend","recipient" to "actor","body" to "Read me","created_at" to Instant.now().toString()))
            "read" -> {assertEquals("incoming",body.text("message_id"));if(attempts.incrementAndGet()==1)throw IllegalStateException("offline");JSONObject()}
            "snapshot" -> snapshot()
            else -> JSONObject()
        }}
        launch(peer=true)
        scenario!!.onActivity {it.onWindowFocusChanged(false)}
        compose.waitUntil(5_000){compose.onAllNodesWithText("Read me").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(0,attempts.get())
        scenario!!.onActivity {it.onWindowFocusChanged(true)}
        try {compose.waitUntil(8_000){attempts.get()>=2}}
        catch(failure:ComposeTimeoutException){
            throw AssertionError("Read retry did not finish: attempts=${attempts.get()}, requests=$requests, lastRead=${Conversations.get("actor","friend").lastRead}",failure)
        }
        compose.onNodeWithText("Read me").assertIsDisplayed()
    }

    @Test fun manyFailedMessagesKeepComposerReachableInLandscapeWithLargeText() {
        val retried = CopyOnWriteArrayList<String>()
        handler = { action, body ->
            when (action) {
                "snapshot" -> snapshot()
                "message_sync", "messages" -> JSONArray()
                "send" -> {
                    retried += body.getString("body")
                    throw IllegalStateException("Offline")
                }
                else -> JSONObject()
            }
        }
        onMain {
            val conversation=Conversations.get("actor","friend")
            repeat(12){index->
                conversation.draft.value="Failed message $index"
                conversation.beginSend()!!.let {conversation.failed(it.id,"Offline. Retry")}
            }
        }
        launch(peer=true)
        scenario!!.onActivity {activity->
            activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            val large=Configuration(activity.resources.configuration).apply{fontScale=1.6f}
            @Suppress("DEPRECATION") activity.resources.updateConfiguration(large,activity.resources.displayMetrics)
        }
        scenario!!.recreate()
        compose.onNodeWithText("Failed message 11").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Message Bob").performClick().performTextInput("New draft")
        try {
            compose.waitUntil(12_000) {
                compose.onAllNodesWithContentDescription("Conversation options").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            capture("failed-messages-landscape-large-text")
        }
        compose.onNodeWithText("New draft").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Failed message 11").assertIsDisplayed()
        compose.onNodeWithTag("compact-retry").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.waitUntil(5_000) { retried.isNotEmpty() }
        assertEquals(listOf("Failed message 11"), retried.toList())
        compose.onNodeWithText("New draft").assertIsDisplayed()
        compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertIsEnabled()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        compose.waitUntil(8_000) {
            compose.onAllNodesWithContentDescription("Conversation options").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("New draft").assertIsDisplayed()
        compose.onNodeWithTag("compact-retry").assertDoesNotExist()
        compose.onNodeWithText("Failed message 11").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("Failed message 11"), retried.toList())
    }

    @Test fun obscuredWindowDoesNotReadUntilFocusReturns() {
        val showMessages=CompletableDeferred<Unit>()
        val reads=AtomicInteger()
        handler={action,body->when(action){
            "message_sync" -> {showMessages.await();if(body.has("after_revision"))JSONArray()else JSONArray().put(obj("id" to "visible","revision" to 1,"sync_revision" to 1,"sender" to "friend","body" to "Visible on return","created_at" to Instant.now().toString()))}
            "read" -> {reads.incrementAndGet();JSONObject()}
            "snapshot" -> snapshot()
            else -> JSONObject()
        }}
        launch(peer=true)
        scenario!!.onActivity {it.onWindowFocusChanged(false)}
        showMessages.complete(Unit)
        compose.waitUntil(5_000){compose.onAllNodesWithText("Visible on return").fetchSemanticsNodes().isNotEmpty()}
        compose.waitForIdle()
        assertEquals(0,reads.get())
        scenario!!.onActivity {it.onWindowFocusChanged(true)}
        compose.waitUntil(5_000){reads.get()==1}
    }

    @Test fun staleNotificationAndAccountRevisionCannotEndCurrentCall() {
        launch(peer=true)
        compose.onNodeWithContentDescription("Voice call").performClick()
        compose.waitUntil(5_000){CallRuntime.coordinator?.call!=null}
        val owner=CallRuntime.coordinator!!
        onMain {context.startService(Intent(context,CallService::class.java).setAction("END")
            .putExtra("actor","actor").putExtra("revision",owner.session.revision-1).putExtra("call_id",owner.call!!.text("id")))}
        compose.waitForIdle()
        assertFalse(owner.closed)
        assertTrue(ended.isEmpty())
        onMain {Api.setTestSession(obj("user" to obj("id" to "other"),"access_token" to "","expires_at" to 9_999_999_999L))}
        compose.waitUntil(5_000){owner.closed}
        assertTrue(ended.isEmpty())
    }

    @Test fun interruptedMarkerEndsOnlyRecordedCallWithoutCapture() {
        remote=call("other-device", "active")
        onMain {CallRuntime.marker(context,CallSession.capture(),"owned-interrupted")}
        launch()
        compose.waitUntil(5_000){ended.contains("owned-interrupted")}
        assertFalse(ended.contains("other-device"))
        assertEquals(0,starts.get())
        assertNull(CallRuntime.coordinator)
    }

    @Test fun friendSearchFailureStaysInDialogAndResetsOnReopen() {
        launch()
        handler={action,_->if(action=="lookup")throw IllegalStateException("Lookup offline") else snapshot()}
        compose.onNodeWithContentDescription("Add friend").performClick()
        compose.onNodeWithText("Username").performTextInput("Bob")
        compose.onNodeWithText("Find friend").performClick()
        compose.waitUntil(5_000){compose.onAllNodesWithText("Lookup offline").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Lookup offline").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Add friend").performClick()
        compose.onNodeWithText("Lookup offline").assertDoesNotExist()
        compose.onNodeWithText("Find friend").assertIsNotEnabled()
    }

    @Test fun delayedLookupCannotPopulateEditedQuery() {
        val answer=CompletableDeferred<Unit>()
        launch()
        handler={action,_->if(action=="lookup"){answer.await();obj("id" to "friend","username" to "Old result")}else snapshot()}
        compose.onNodeWithContentDescription("Add friend").performClick()
        compose.onNodeWithText("Username").performTextInput("Bob")
        compose.onNodeWithText("Find friend").performClick()
        compose.onNodeWithText("Username").performTextReplacement("Carol")
        answer.complete(Unit)
        compose.waitForIdle()
        compose.onNodeWithText("Old result").assertDoesNotExist()
        compose.onNodeWithText("Send request").assertDoesNotExist()
    }

    @Test fun passwordFailureVisibleWithKeyboardLandscapeAndLargeText() {
        launch()
        scenario!!.onActivity {activity->
            activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            val configuration=Configuration(activity.resources.configuration).apply{fontScale=1.6f}
            @Suppress("DEPRECATION") activity.resources.updateConfiguration(configuration,activity.resources.displayMetrics)
        }
        scenario!!.recreate()
        val failPassword=CompletableDeferred<Unit>()
        handler={action,_->if(action=="password"){failPassword.await();throw IllegalStateException("Current password is incorrect")}else snapshot()}
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithTag("settings-content").performScrollToNode(hasText("Current password"))
        compose.onNodeWithText("Current password").performTextInput("wrong")
        compose.onNodeWithTag("settings-content").performScrollToNode(hasText("New password"))
        compose.onNodeWithText("New password").performTextInput("NewPassword123")
        compose.onNodeWithTag("settings-content").performScrollToNode(hasText("Change password") and hasClickAction())
        compose.onNode(hasText("Change password") and hasClickAction()).performClick()
        compose.waitUntil(5_000){requests.contains("password")}
        failPassword.complete(Unit)
        compose.waitUntil(5_000){compose.onAllNodesWithText("Current password is incorrect").fetchSemanticsNodes().isNotEmpty()}
        capture("password-error-before-visibility-check")
        compose.waitUntil(5_000){runCatching {compose.onNodeWithText("Current password is incorrect").assertIsDisplayed()}.isSuccess}
        capture("password-error-landscape-large-text")
        compose.onNodeWithText("Current password").assertIsDisplayed()
        compose.onNodeWithText("Current password is incorrect").assertIsDisplayed()
        compose.onNodeWithText("Done").assertIsDisplayed().performClick()
    }
}
