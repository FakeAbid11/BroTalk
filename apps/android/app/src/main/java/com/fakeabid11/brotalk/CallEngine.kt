package com.fakeabid11.brotalk

import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.AudioOptions
import io.livekit.android.RoomOptions
import io.livekit.android.audio.AudioBufferCallbackDispatcher
import io.livekit.android.audio.AudioBufferCallback
import io.livekit.android.audio.ScreenAudioCapturer
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.LocalVideoTrackOptions
import io.livekit.android.room.track.LocalAudioTrackOptions
import io.livekit.android.room.track.VideoCaptureParameter
import io.livekit.android.room.track.screencapture.ScreenCaptureParams
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import livekit.org.webrtc.*
import livekit.org.webrtc.audio.JavaAudioDeviceModule
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Each consent result gets a new instance, even when the settings are identical.
// A delayed projection callback can only stop its own capture.
internal class ScreenShare(val width: Int, val fps: Int, val deviceAudio: Boolean)

internal class CallEngine(private val context: Context, val id: String, private val caller: Boolean, private val videoCall: Boolean, private val session: CallSession, private val terminal: (String) -> Unit) : OwnedCallMedia {
    override val engine: CallEngine get() = this
    companion object { var current: CallEngine? = null }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pc: PeerConnection? = null
    private var factory: PeerConnectionFactory? = null
    private var adm: JavaAudioDeviceModule? = null
    private val directAudio = AudioBufferCallbackDispatcher()
    private var screenAudio: ScreenAudioCapturer? = null
    private var egl: EglBase? = null
    private var audio: AudioTrack? = null
    private var audioSource: AudioSource? = null
    private var cameraTrack: VideoTrack? = null
    private var cameraSource: VideoSource? = null
    private var cameraCapturer: CameraVideoCapturer? = null
    private var cameraHelper: SurfaceTextureHelper? = null
    private var screenTrack: VideoTrack? = null
    private var screenSource: VideoSource? = null
    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenHelper: SurfaceTextureHelper? = null
    private var remoteCamera: VideoTrack? = null
    private var remoteScreen: VideoTrack? = null
    private var room: Room? = null
    private val fallbackMicrophones = mutableSetOf<io.livekit.android.room.track.LocalAudioTrack>()
    private var lkCamera: io.livekit.android.room.track.VideoTrack? = null
    private var lkScreen: io.livekit.android.room.track.VideoTrack? = null
    private val transceivers = mutableListOf<RtpTransceiver>()
    private val candidates = mutableListOf<IceCandidate>()
    private var lastSignal = 0L
    private var connected = false
    private var switching = false
    private var stopped by mutableStateOf(false)
    val isStopped: Boolean get() = stopped
    private var signalJob: Job? = null
    private var startupJob: Job? = null
    private var fallbackJob: Job? = null
    private val cameraChanges = Mutex()
    private val shareChanges = Mutex()
    var status by mutableStateOf("Connecting directly…"); private set
    var quality by mutableStateOf<CallQuality?>(null); private set
    private var qualityJob: Job? = null

    private fun clearQuality() {
        qualityJob?.cancel()
        qualityJob = null
        quality = null
    }

    // Use the SDK's regular media statistics. No separate ping traffic or network calls.
    private fun monitorQuality(read: (RTCStatsCollectorCallback) -> Unit) {
        clearQuality()
        qualityJob = scope.launch {
            while (isActive && !stopped && session.isCurrent()) {
                quality = try {
                    withTimeoutOrNull(2_000) {
                        suspendCancellableCoroutine<CallQuality?> { result ->
                            read(RTCStatsCollectorCallback { report ->
                                if (result.isActive) {
                                    val stats = report?.statsMap?.values.orEmpty().map {
                                        RouteStat(it.type, it.id, it.members)
                                    }
                                    result.resume(callQuality(stats))
                                }
                            })
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                delay(5_000)
            }
        }
    }
    internal var microphoneState by mutableStateOf(MicrophoneState.Unmuting); private set
    val muted: Boolean get() = microphoneState == MicrophoneState.Muted
    private val noisePreference = context.audioPreferences.noiseSuppression
    var noiseSuppressionStatus by mutableStateOf(
        if (noisePreference.value) NoiseSuppressionStatus.Starting else NoiseSuppressionStatus.Disabled,
    ); private set
    private val noiseProcessor: MicrophoneNoiseSuppression = MicrophoneNoiseSuppression(noisePreference.value, onStatus = {
        scope.launch { noiseSuppressionStatus = currentNoiseStatus() }
    })

    init {
        // A minimized call can change audio settings while the call screen is absent.
        // The service owns this subscription and cancels it along with the call.
        scope.launch {
            noisePreference.collect { enabled ->
                if (!stopped && session.isCurrent()) noiseProcessor.setEnabled(enabled)
            }
        }
    }
    private var noiseCallback: AudioBufferCallback? = null
    private var microphoneOpen = false
    private val microphone = MicrophoneController(scope,
        onState = { microphoneState = it },
        onError = { error = it },
        onUnsafe = { endForUnsafeMicrophone() },
    )
    var camera by mutableStateOf(videoCall); private set
    var activeShare by mutableStateOf<ScreenShare?>(null); private set
    val sharing: Boolean get() = activeShare != null
    var remoteSharing by mutableStateOf(false); private set
    var sharingAudio by mutableStateOf(false); private set
    var speaker by mutableStateOf(true); private set
    var transport by mutableStateOf("direct"); private set
    var renderVersion by mutableIntStateOf(0); private set
    var error by mutableStateOf(""); private set
    private val manager = context.getSystemService(AudioManager::class.java)
    fun launch(block: suspend () -> Unit) { scope.launch { try { block() } catch(e: CancellationException) { throw e } catch(e: Exception) { error=e.message ?: "Call operation failed"; if(e is SecurityException) { stop(); terminal(error) } else if(pc == null && room == null && !stopped) scheduleFallback(0) } } }
    override fun start(initialTransport: String) {
        if(stopped)return
        current=this
        applyAudioRoute()
        startupJob=scope.launch {
            establishCallTransport(initialTransport=="livekit", {session.isCurrent()&&!stopped}, ::connectDirect, {if(!stopped)fallback()}) {failure->
                error=failure.message?:"Call session ended";stop();terminal(error)
            }
        }
    }
    private suspend fun connectDirect() {
            if(!session.isCurrent()) throw CancellationException("Session changed")
            if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) throw SecurityException("Microphone permission was revoked")
            applyAudioRoute()
            LiveKit.init(context)
            egl=EglBase.create()
            noiseProcessor.reset()
            noiseCallback = noiseProcessor.newCallback()
            directAudio.bufferCallback = noiseCallback
            adm=JavaAudioDeviceModule.builder(context)
                .setInputSampleRate(48_000).setUseStereoInput(false).setAudioFormat(AudioFormat.ENCODING_PCM_16BIT)
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setUseHardwareAcousticEchoCanceler(Build.VERSION.SDK_INT >= 29)
                .setUseHardwareNoiseSuppressor(Build.VERSION.SDK_INT >= 29)
                .setAudioBufferCallback(directAudio).createAudioDeviceModule()
            adm!!.setMicrophoneMute(true)
            factory=PeerConnectionFactory.builder().setAudioDeviceModule(adm)
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl!!.eglBaseContext,true,true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl!!.eglBaseContext)).createPeerConnectionFactory()
            val config=PeerConnection.RTCConfiguration(listOf(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer(),PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()))
            config.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN
            pc=factory!!.createPeerConnection(config,object: PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    scope.launch {
                        if (stopped || switching || transport != "direct") return@launch
                        connected=state==PeerConnection.IceConnectionState.CONNECTED || state==PeerConnection.IceConnectionState.COMPLETED
                        if (!connected) clearQuality()
                        else if (qualityJob == null) pc?.let { peer -> monitorQuality { peer.getStats(it) } }
                        if(connected) { fallbackJob?.cancel(); status="Connected directly" }
                        else if(state==PeerConnection.IceConnectionState.FAILED || state==PeerConnection.IceConnectionState.DISCONNECTED) { status="Reconnecting…"; scheduleFallback(7000) }
                    }
                }
                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
                override fun onIceCandidate(candidate: IceCandidate?) { candidate ?: return; launch { signal(obj("type" to "ice","candidate" to obj("candidate" to candidate.sdp,"sdpMid" to candidate.sdpMid,"sdpMLineIndex" to candidate.sdpMLineIndex))) } }
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
                override fun onAddStream(stream: MediaStream?) {}
                override fun onRemoveStream(stream: MediaStream?) {}
                override fun onDataChannel(channel: DataChannel?) {}
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
                // Read receivers from the negotiated slots after setRemoteDescription completes.
                override fun onTrack(transceiver: RtpTransceiver?) {}
            }) ?: throw IllegalStateException("Could not create media connection")
            audioSource=factory!!.createAudioSource(MediaConstraints().apply {
                optional.addAll(listOf("googEchoCancellation", "googAutoGainControl", "googHighpassFilter",
                    "googNoiseSuppression", "googTypingNoiseDetection").map { MediaConstraints.KeyValuePair(it, "true") })
            })
            audio=factory!!.createAudioTrack("microphone",audioSource)
            microphone.replace(directMicrophone(adm!!, audio!!))
            if(stopped)return
            // Only the offerer creates media sections. An answer must use the sections
            // created by the remote offer, otherwise local tracks remain unnegotiated.
            if(caller) {
                transceivers += pc!!.addTransceiver(audio, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV,listOf("local")))
                transceivers += pc!!.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV,listOf("local")))
                transceivers += pc!!.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV,listOf("screen")))
                transceivers += pc!!.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV,listOf("screen-audio")))
            }
            if(camera) enableCamera(true)
            if(caller) { val offer=createSdp(true); setSdp(offer,false); signal(obj("type" to "offer","sdp" to offer.description)) }
            signalJob=scope.launch {
                while(isActive && !stopped && transport=="direct") {
                    runCatching {
                        val signals=request("signals",obj("id" to id,"after" to lastSignal)) as org.json.JSONArray
                        for(s in signals.objects()) {
                            val p=s.getJSONObject("payload")
                            when(p.text("type")) {
                                "offer" -> if(!caller) { setSdp(SessionDescription(SessionDescription.Type.OFFER,p.text("sdp")),true);bindAnswerMedia();refreshRemoteVideo();val answer=createSdp(false);setSdp(answer,false);signal(obj("type" to "answer","sdp" to answer.description)) }
                                "answer" -> if(pc?.signalingState()==PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {setSdp(SessionDescription(SessionDescription.Type.ANSWER,p.text("sdp")),true);refreshRemoteVideo()}
                                "ice" -> { val c=p.getJSONObject("candidate"); val candidate=IceCandidate(c.text("sdpMid"),c.optInt("sdpMLineIndex"),c.text("candidate"));if(pc?.remoteDescription!=null) pc?.addIceCandidate(candidate) else candidates+=candidate }
                            }
                            if(pc?.remoteDescription!=null) { candidates.forEach { pc?.addIceCandidate(it) };candidates.clear() }
                            lastSignal=s.getLong("id")
                        }
                    }
                    delay(1400)
                }
            }
            scheduleFallback(14000)
    }
    private fun scheduleFallback(ms: Long) { fallbackJob?.cancel(); fallbackJob=scope.launch { delay(ms); fallbackJob=null; if(!connected && !stopped) fallback() } }
    override fun update(call: JSONObject) { if(stopped)return;if(call.text("status")!="active"){stop();return};val shared=call.optBoolean(if(caller)"callee_sharing"else"caller_sharing");if(shared!=remoteSharing){remoteSharing=shared;renderVersion++};if(call.text("transport")=="livekit" && transport!="livekit" && !switching) launch { fallback() } }
    private suspend fun signal(payload: JSONObject) { request("signal",obj("id" to id,"payload" to payload)) }
    private suspend fun createSdp(offer: Boolean): SessionDescription = suspendCancellableCoroutine { c ->
        val observer=object:SdpObserver { override fun onCreateSuccess(s:SessionDescription?) { if(c.isActive) if(s!=null)c.resume(s) else c.resumeWithException(IllegalStateException("No session description")) };override fun onCreateFailure(e:String?){if(c.isActive)c.resumeWithException(IllegalStateException(e))};override fun onSetSuccess(){};override fun onSetFailure(e:String?){} }
        if(offer) pc!!.createOffer(observer,MediaConstraints()) else pc!!.createAnswer(observer,MediaConstraints())
    }
    private suspend fun setSdp(s: SessionDescription, remote: Boolean): Unit = suspendCancellableCoroutine { c ->
        val observer=object:SdpObserver {override fun onCreateSuccess(s:SessionDescription?){};override fun onCreateFailure(e:String?){};override fun onSetSuccess(){if(c.isActive)c.resume(Unit)};override fun onSetFailure(e:String?){if(c.isActive)c.resumeWithException(IllegalStateException(e))} }
        if(remote) pc!!.setRemoteDescription(observer,s) else pc!!.setLocalDescription(observer,s)
    }
    private fun bindAnswerMedia() {
        // getTransceivers invalidates earlier wrappers, so retain this negotiated list
        // for subsequent camera and screen changes instead of querying it repeatedly.
        val negotiated=pc!!.transceivers
        val slots=CallPolicy.negotiatedMediaIndices(negotiated.map { it.mid }).map { negotiated[it] }
        val kinds=listOf(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO)
        slots.forEachIndexed { index, transceiver ->
            check(transceiver.mediaType==kinds[index]) {"Unexpected call media type"}
            check(transceiver.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)) {"Could not enable bidirectional media"}
        }
        transceivers.clear();transceivers.addAll(slots)
        check(transceivers[0].sender.setTrack(audio,false)) {"Could not attach microphone"}
        check(transceivers[1].sender.setTrack(cameraTrack,false)) {"Could not attach camera"}
        transceivers[0].sender.setStreams(listOf("local"))
        transceivers[1].sender.setStreams(listOf("local"))
        transceivers[2].sender.setStreams(listOf("screen"))
        transceivers[3].sender.setStreams(listOf("screen-audio"))
    }
    private fun refreshRemoteVideo() {
        remoteCamera=transceivers.getOrNull(1)?.receiver?.track() as? VideoTrack
        remoteScreen=transceivers.getOrNull(2)?.receiver?.track() as? VideoTrack
        renderVersion++
    }
    private suspend fun fallback() {
        if (switching || stopped) return
        switching = true
        startupJob?.takeUnless {it===currentCoroutineContext()[Job]}?.cancel()
        signalJob?.cancel()
        fallbackJob?.cancel()
        fallbackJob = null
        microphone.replace(null)
        if(stopped)return
        val wasSharing = sharing
        runCatching { releaseDirect() }
        transport = "livekit"
        renderVersion++
        if (wasSharing) error = "Screen sharing stopped while switching connections. Start sharing again."
        try {
            boundedRetry(3, 30_000, longArrayOf(1_000, 3_000), retryable = { it !is SecurityException && session.isCurrent() && !stopped }) { attempt ->
                if (stopped || !session.isCurrent()) throw CancellationException("Call ended")
                status = "Connecting through fallback… (${attempt + 1}/3)"
                releaseFallback()
                try {
                    withTimeout(8_000) {
                        request("call_fallback", obj("id" to id))
                        if (wasSharing) request("call_media", obj("id" to id, "sharing" to false))
                        connectFallback()
                    }
                } catch (failure: Exception) { releaseFallback(); throw failure }
            }
        } catch (cancelled: CancellationException) {
            if (cancelled is TimeoutCancellationException) { error = "Fallback connection timed out"; stop(); terminal(error) }
            else {
                if(!session.isCurrent() && !stopped) {stop();terminal("Call session ended")}
                throw cancelled
            }
        } catch (failure: Exception) {
            error = failure.message ?: "Could not reconnect the call"
            stop()
            terminal(error)
        } finally { switching = false }
    }
    private fun releaseFallback() {
        clearQuality()
        microphone.replace(null)
        val old = room
        room = null
        if (old != null) renderVersion++
        runCatching { old?.setMicrophoneMute(true) }
        runCatching { old?.disconnect() }
        runCatching { old?.release() }
        fallbackMicrophones.clear()
        lkCamera = null
        lkScreen = null
    }
    private suspend fun connectFallback() {
        run {
            val credentials=request("call_token",obj("id" to id)) as JSONObject
            noiseProcessor.reset()
            noiseCallback = noiseProcessor.newCallback()
            val r=LiveKit.create(context,
                RoomOptions(adaptiveStream=true,dynacast=true,audioTrackCaptureDefaults=LocalAudioTrackOptions(
                    noiseSuppression=true,echoCancellation=true,autoGainControl=true,highPassFilter=true,typingNoiseDetection=true)),
                LiveKitOverrides(audioOptions=AudioOptions(javaAudioDeviceModuleCustomizer={ builder ->
                    // Keep LiveKit's dispatcher: local tracks install our filter through it.
                    builder.setInputSampleRate(48_000).setUseStereoInput(false).setAudioFormat(AudioFormat.ENCODING_PCM_16BIT)
                })))
            room=r
            r.setMicrophoneMute(true)
            scope.launch { r.events.collect { event ->
                if(stopped || room!==r)return@collect
                when(event) {
                    is RoomEvent.TrackSubscribed -> { if(event.track is io.livekit.android.room.track.VideoTrack) { if(event.publication.source==Track.Source.SCREEN_SHARE) lkScreen=event.track as io.livekit.android.room.track.VideoTrack else lkCamera=event.track as io.livekit.android.room.track.VideoTrack;renderVersion++ } }
                    is RoomEvent.TrackUnsubscribed -> { if(event.track==lkScreen)lkScreen=null;if(event.track==lkCamera)lkCamera=null;renderVersion++ }
                    is RoomEvent.Reconnecting -> { clearQuality();microphone.replace(null);status="Reconnecting fallback…"; scope.launch { fallback() } }
                    is RoomEvent.Reconnected -> { applyAudioRoute();microphone.replace(fallbackMicrophone(r));status="Connected through fallback";monitorQuality { r.getPublisherRTCStats(it) } }
                    is RoomEvent.TrackPublished -> if(event.participant===r.localParticipant && event.publication.source==Track.Source.MICROPHONE) { applyAudioRoute();applyScreenAudio();microphone.refresh(fromTrackEvent=true) }
                    is RoomEvent.TrackUnmuted -> if(event.participant===r.localParticipant && event.publication.source==Track.Source.MICROPHONE) microphone.refresh(fromTrackEvent=true)
                    is RoomEvent.Disconnected -> if(!stopped) { clearQuality();status="Reconnecting fallback…"; scope.launch { fallback() } }
                    else -> Unit
                }
            } }
            r.connect(credentials.text("url"),credentials.text("token"))
            if(stopped){r.disconnect();return}
            applyAudioRoute()
            microphone.replace(fallbackMicrophone(r))
            applyCameraIntent()
            if(stopped || room!==r)return
            status="Connected through fallback";renderVersion++
            monitorQuality { r.getPublisherRTCStats(it) }
        }
    }
    suspend fun enableCamera(enabled: Boolean) {
        if(stopped)return
        if(enabled)CallService.promoteCapture(session, camera = true)
        camera=enabled
        applyCameraIntent()
    }
    private suspend fun applyCameraIntent() = cameraChanges.withLock {
        if(stopped)return@withLock
        val r=room
        if(r!=null) {
            reconcileCameraIntent({!stopped&&room===r},{camera}) {r.localParticipant.setCameraEnabled(it)}
            if(stopped || room!==r)return@withLock
            renderVersion++
            return@withLock
        }
        val enabled=camera
        if(enabled && cameraTrack==null) {
            val enumerator=Camera2Enumerator(context)
            val device=enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) } ?: enumerator.deviceNames.firstOrNull() ?: throw IllegalStateException("No camera available")
            cameraCapturer=enumerator.createCapturer(device,null)
            cameraHelper=SurfaceTextureHelper.create("BroTalkCamera",egl!!.eglBaseContext)
            cameraSource=factory!!.createVideoSource(false)
            cameraCapturer!!.initialize(cameraHelper,context,cameraSource!!.capturerObserver)
            cameraTrack=factory!!.createVideoTrack("camera",cameraSource)
            transceivers.getOrNull(1)?.sender?.setTrack(cameraTrack,false)
        }
        if(enabled) cameraCapturer?.startCapture(1280,720,30) else cameraCapturer?.stopCapture()
        cameraTrack?.setEnabled(enabled);renderVersion++
    }
    fun flipCamera(){if(stopped)return;cameraCapturer?.switchCamera(null); (room?.localParticipant?.getTrackPublication(Track.Source.CAMERA)?.track as? io.livekit.android.room.track.LocalVideoTrack)?.switchCamera()}
    fun toggleMute(){if(stopped)return;error="";microphone.toggle()}
    private fun currentNoiseStatus(): NoiseSuppressionStatus = noiseProcessor.status

    private fun directMicrophone(module: JavaAudioDeviceModule, track: AudioTrack) = GatedMicrophoneEndpoint(
        current = { !stopped && adm===module && audio===track },
        captureMuted = module::setMicrophoneMute,
        mixerEnabled = { microphoneOpen=it;applyScreenAudio() },
        silenceTracks = { track.setEnabled(false) && !track.enabled() },
        enableTrack = { track.setEnabled(true) && track.enabled() },
        trackIsLive = { track.enabled() },
    )

    private fun fallbackMicrophone(r: Room) = GatedMicrophoneEndpoint(
        current = { !stopped && room===r },
        captureMuted = r::setMicrophoneMute,
        mixerEnabled = { microphoneOpen=it;applyScreenAudio() },
        silenceTracks = {
            val publication=r.localParticipant.getTrackPublication(Track.Source.MICROPHONE)
            fallbackMicrophones.forEach { it.enabled=false }
            publication?.muted=true
            fallbackMicrophones.none { it.enabled } && publication?.track?.enabled != true
        },
        enableTrack = {
            val enabled=r.localParticipant.setMicrophoneEnabled(true)
            if(stopped || room!==r) false else {
                val publication=r.localParticipant.getTrackPublication(Track.Source.MICROPHONE)
                (publication?.track as? io.livekit.android.room.track.LocalAudioTrack)?.let { fallbackMicrophones += it }
                enabled
            }
        },
        trackIsLive = {
            val publication=r.localParticipant.getTrackPublication(Track.Source.MICROPHONE)
            publication!=null && !publication.muted && publication.track?.enabled==true
        },
    )

    private fun applyScreenAudio() {
        // The SDK mixes device audio after microphone zeroing. Detach the mixer until
        // unmute has completed so delayed publication cannot send shared audio either.
        val callback=screenAudio.takeIf { microphoneOpen }
        noiseProcessor.setCaptureOpen(microphoneOpen)
        noiseProcessor.mixer=callback
        directAudio.bufferCallback=noiseCallback
        (room?.localParticipant?.getTrackPublication(Track.Source.MICROPHONE)?.track as? io.livekit.android.room.track.LocalAudioTrack)?.let { fallbackMicrophones += it }
        // Reconnect temporarily removes publications. Retained tracks still give
        // access to the room's shared callback dispatcher during that interval.
        fallbackMicrophones.forEach { it.setAudioBufferCallback(noiseCallback) }
    }

    private fun endForUnsafeMicrophone() {
        error="Could not mute safely, so the call was ended."
        stop()
        terminal(error)
    }
    private suspend fun request(action: String, body: JSONObject = JSONObject()): Any {
        if (!session.isCurrent()) { stop(); terminal("Call session ended"); throw CancellationException("Session changed") }
        return Api.callAt(session.revision, action, body)
    }
    @Suppress("DEPRECATION") private fun applyAudioRoute(){if(stopped)return;manager.mode=AudioManager.MODE_IN_COMMUNICATION;manager.isSpeakerphoneOn=speaker}
    fun toggleSpeaker(){if(stopped)return;speaker=!speaker;applyAudioRoute()}
    suspend fun share(data: Intent, next: ScreenShare, replacing: ScreenShare?): Unit = shareChanges.withLock {
        if (stopped || !session.isCurrent() || activeShare !== replacing) return@withLock
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission is required for screen sharing during a call"
        }
        val r = room
        check(!switching && (r != null || (pc != null && transceivers.size == 4))) {
            "Wait for the call to connect before sharing your screen."
        }
        // Android allows a single projection. Keep sharing through the picker, then
        // replace just the screen publication without toggling the peer's stage.
        if (replacing != null) releaseCapture()
        if (stopped || switching || room !== r) return@withLock
        try {
            startCapture(data, next, r)
            if (stopped || switching || room !== r) return@withLock
            activeShare = next
            if (replacing == null) request("call_media", obj("id" to id, "sharing" to true))
        } catch (failure: Exception) {
            if (!stopped && !switching && room === r) {
                runCatching { releaseCapture() }
                finishShare()
            }
            if (failure is CancellationException) throw failure
            throw IllegalStateException("Couldn’t start screen sharing. Choose a screen again.", failure)
        }
    }

    private suspend fun startCapture(data: Intent, next: ScreenShare, r: Room?) {
        val metrics=context.resources.displayMetrics
        val dimensions=CallPolicy.captureDimensions(metrics.widthPixels,metrics.heightPixels,next.width)
        val fps = next.fps
        val deviceAudio = next.deviceAudio
        if(r!=null) {
            r.screenShareTrackCaptureDefaults=LocalVideoTrackOptions(isScreencast=true,captureParams=VideoCaptureParameter(dimensions.first,dimensions.second,fps))
            check(r.localParticipant.setScreenShareEnabled(true,ScreenCaptureParams(data,11,callNotification(context),onStop={launch{stopShare(next)}}))) {"Screen sharing could not start"}
            if(stopped || room!==r)return
            if (deviceAudio && Build.VERSION.SDK_INT >= 29) {
                check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    "Microphone permission was revoked while starting device audio"
                }
                val track=r.localParticipant.getTrackPublication(Track.Source.SCREEN_SHARE)?.track
                screenAudio=ScreenAudioCapturer.createFromScreenShareTrack(track)?.apply{gain=0.7f}
                applyScreenAudio();sharingAudio=screenAudio!=null
            }
            return
        }
        CallService.promoteCapture(session, true)
        check(!stopped && !switching && pc!=null && transceivers.size==4) {"Call connection changed. Start screen sharing again."}
        screenCapturer=ScreenCapturerAndroid(data,object: MediaProjection.Callback(){override fun onStop(){launch { stopShare(next) }}})
        screenHelper=SurfaceTextureHelper.create("BroTalkScreen",egl!!.eglBaseContext)
        screenSource=factory!!.createVideoSource(true)
        screenCapturer!!.initialize(screenHelper,context,screenSource!!.capturerObserver)
        screenCapturer!!.startCapture(dimensions.first,dimensions.second,fps)
        if (deviceAudio && Build.VERSION.SDK_INT >= 29) {
            check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                "Microphone permission was revoked while starting device audio"
            }
            screenAudio=ScreenAudioCapturer(screenCapturer!!.mediaProjection?:throw IllegalStateException("Screen capture stopped")).apply{gain=0.7f}
            applyScreenAudio();sharingAudio=true
        }
        screenTrack=factory!!.createVideoTrack("screen",screenSource)
        check(transceivers[2].sender.setTrack(screenTrack,false)) { "Could not attach the shared screen" }
    }

    suspend fun stopShare(expected: ScreenShare) = shareChanges.withLock {
        if (stopped || activeShare !== expected) return@withLock
        releaseCapture()
        finishShare()
    }

    private suspend fun releaseCapture() {
        stopScreenAudio()
        room?.localParticipant?.let { participant ->
            // A revoked projection may already have been unpublished by the SDK.
            check(participant.setScreenShareEnabled(false) ||
                participant.getTrackPublication(Track.Source.SCREEN_SHARE) == null) {
                "Couldn’t stop screen sharing. Try again."
            }
        }
        if(stopped)return
        transceivers.getOrNull(2)?.sender?.setTrack(null,false)
        val capturer=screenCapturer;screenCapturer=null;runCatching { capturer?.stopCapture() };capturer?.dispose()
        screenTrack?.dispose();screenTrack=null;screenSource?.dispose();screenSource=null;screenHelper?.dispose();screenHelper=null
    }

    private suspend fun finishShare() {
        if (stopped) return
        activeShare = null
        CallService.promoteCapture(session, false)
        runCatching { request("call_media", obj("id" to id, "sharing" to false)) }
    }
    val canRenderVideo: Boolean
        get() = !stopped && (if (transport == "livekit") room != null else egl != null)

    // The view owns the renderer. Detach from the exact track we bound, even after a reconnect.
    fun attach(renderer: TextureViewRenderer, local: Boolean): () -> Unit {
        val activeRoom = room
        if (activeRoom != null) {
            activeRoom.initVideoRenderer(renderer)
            val track = when {
                local -> activeRoom.localParticipant.getTrackPublication(Track.Source.CAMERA)?.track
                    as? io.livekit.android.room.track.VideoTrack
                remoteSharing -> lkScreen ?: lkCamera
                else -> lkCamera
            }
            track?.addRenderer(renderer)
            return { track?.removeRenderer(renderer) }
        }
        renderer.init(egl?.eglBaseContext, null)
        val track = if (local) cameraTrack else if (remoteSharing) remoteScreen else remoteCamera
        track?.addSink(renderer)
        return { track?.removeSink(renderer) }
    }
    fun hangup(onEnded: () -> Unit = {}) { stop(); terminal(""); onEnded() }
    private fun stopScreenAudio(){
        noiseProcessor.mixer=null
        if(Build.VERSION.SDK_INT>=29)runCatching{screenAudio?.releaseAudioResources()}
        screenAudio=null;sharingAudio=false
    }
    private fun releaseDirect(){
        clearQuality()
        // Close the sender before optional capture/resource cleanup can fail.
        runCatching { pc?.close() };runCatching { pc?.dispose() };pc=null;transceivers.clear();remoteCamera=null;remoteScreen=null
        runCatching { stopScreenAudio() }
        runCatching { audio?.dispose() };audio=null
        runCatching { audioSource?.dispose() };audioSource=null
        runCatching { cameraCapturer?.stopCapture() };runCatching { cameraCapturer?.dispose() };cameraCapturer=null
        runCatching { screenCapturer?.stopCapture() };runCatching { screenCapturer?.dispose() };screenCapturer=null
        runCatching { cameraTrack?.dispose() };cameraTrack=null;runCatching { screenTrack?.dispose() };screenTrack=null
        runCatching { cameraSource?.dispose() };cameraSource=null;runCatching { screenSource?.dispose() };screenSource=null
        runCatching { cameraHelper?.dispose() };cameraHelper=null;runCatching { screenHelper?.dispose() };screenHelper=null
        runCatching { factory?.dispose() };factory=null;runCatching { adm?.release() };adm=null
        activeShare=null
    }
    override fun stop(){
        if(stopped)return
        stopped=true;microphone.close();microphoneOpen=false;noiseProcessor.close();scope.cancel()
        runCatching { adm?.setMicrophoneMute(true) };runCatching { room?.setMicrophoneMute(true) }
        runCatching { room?.disconnect() }
        runCatching { releaseDirect() }
        runCatching { room?.release() };room=null;fallbackMicrophones.clear()
        runCatching { egl?.release() };egl=null
        runCatching { manager.mode=AudioManager.MODE_NORMAL }
        if(current===this)current=null
    }
}
