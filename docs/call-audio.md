# Microphone noise suppression

This change is unreleased. Android and Windows use an on-device RNNoise model to reduce microphone background noise. This is an open-source voice filter; it is not Discord's proprietary Krisp integration, and its quality has not been compared with Discord.

**AI noise suppression** is enabled by default. Android exposes the switch under **More** in an active call. Windows exposes it beside the call controls. Each device remembers its setting for subsequent calls. Switching it off bypasses RNNoise and keeps basic microphone processing, including echo cancellation and automatic microphone level adjustment. Android also retains its platform noise suppression while AI filtering is active; Windows requests that the browser disable basic noise suppression while RNNoise is active.

The filter processes microphone audio locally before transmission. There is no extra voice-upload service or model download during a call. Windows ships the WebAssembly model inside its local worklet; Android ships native libraries for its supported architectures. The status distinguishes an active AI filter from startup, a basic-filter fallback, and an intentionally disabled AI filter. If the AI processor cannot load or support the capture format, the call uses basic microphone processing and displays that state.

Microphone muting remains separate from noise suppression. Muting must silence the capture and the outgoing track immediately, including during initialization, device replacement, publication, or recovery. Ending a call must release capture, processing resources, and pending work. A delayed filter initialization must not reopen capture after hang-up.

Windows shared device audio uses a separate track and bypasses the microphone filter. Android applies RNNoise to microphone samples before mixing in optional shared device audio. Android's existing WebRTC processing still receives the combined channel, and mute continues to silence both microphone and shared device audio on that channel.

## Verification

All compilation and tests run in GitHub Actions. The added automated checks cover model loading and processing with synthetic audio, microphone lifecycle races, filter settings, and Android's native integration on API 34 and 35. Their results are recorded in [verification.md](verification.md). These checks do not establish how natural speech sounds on a particular microphone.

Before release, listen on a phone and laptop in both call directions with a fan, typing, and speech. Compare the filter on and off, confirm quiet speech remains understandable, and check delay, CPU use, and Android battery consumption. Repeat with direct and fallback calls, headphones and speakerphone, mute/unmute, microphone changes, background/return, and screen sharing with device audio. Verify that turning suppression off or changing its setting never changes mute intent and that hang-up releases all capture.
