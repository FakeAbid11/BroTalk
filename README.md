# BroTalk

Private conversations between friends on Windows and Android.

Windows uses React, TypeScript, Rust, and Tauri. Android uses Kotlin and Jetpack Compose. Supabase provides invitation-only accounts and messaging; calls try direct WebRTC before falling back to LiveKit. Firebase delivers Android notifications.

All verification, compilation, and packaging runs in GitHub Actions. Development takes place on feature branches; `main` contains reviewed release candidates.

Implementation is in progress. Service credentials belong in GitHub Actions secrets and backend secret storage, never in source control.
