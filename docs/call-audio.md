# Microphone noise suppression

BroTalk v0.1.7 adds an on-device RNNoise model to reduce microphone background noise on Android and Windows. Speech quality depends on each microphone and environment.

**AI noise suppression** is on by default. Each device remembers your choice across calls and app restarts.

- On Android v0.1.8 and later, open **Settings → Audio** or use the switch in the active call. Both switches change the same setting. If you minimize a call and change it in Settings, the microphone filter updates during that call.
- On Android v0.1.7, expand an active call and tap **More**. The switch is below **Speaker**.
- On Windows, use **AI noise suppression** beside the active call controls. In a compact v0.1.9 window, **Call options** contains the microphone and camera selectors and screen sharing settings.

Switching it off bypasses RNNoise and keeps basic microphone processing, including echo cancellation and automatic microphone level adjustment. Android also retains its platform noise suppression while AI filtering is active. Windows requests that the browser disable basic noise suppression while RNNoise is active.

The filter processes microphone audio locally before transmission. There is no extra voice-upload service or model download during a call. Windows ships the WebAssembly model inside its local worklet; Android ships native libraries for its supported architectures. The status distinguishes an active AI filter from startup, a basic-filter fallback, and an intentionally disabled AI filter. If the AI processor cannot load or support the capture format, the call uses basic microphone processing and displays that state.

Microphone muting remains separate from noise suppression. Muting must silence the capture and the outgoing track immediately, including during initialization, device replacement, publication, or recovery. Ending a call must release capture, processing resources, and pending work. A delayed filter initialization must not reopen capture after hang-up.

Windows shared device audio uses a separate track and bypasses the microphone filter. Android applies RNNoise to microphone samples before mixing in optional shared device audio. Android's existing WebRTC processing still receives the combined channel, and mute continues to silence both microphone and shared device audio on that channel.

## Verification

All compilation and tests run in GitHub Actions. The added automated checks cover model loading and processing with synthetic audio, microphone lifecycle races, filter settings, and Android's native integration on API 34 and 35. Their results are recorded in [verification.md](verification.md). These checks do not establish how natural speech sounds on a particular microphone.

Device verification remains to be reported separately. On a phone and laptop, test both call directions with a fan, typing, and speech. Compare the filter on and off, confirm quiet speech remains understandable, and check delay, CPU use, and Android battery consumption. Repeat with direct and fallback calls, headphones and speakerphone, mute/unmute, microphone changes, background/return, and screen sharing with device audio. Verify that turning suppression off or changing its setting never changes mute intent and that hang-up releases all capture.
