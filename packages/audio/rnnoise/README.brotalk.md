RNNoise v0.1 sources, unchanged from Xiph.Org commit
`cdf196b1e9de2f8ff1003328ebf9a4316477429d` (signed tag `v0.1`).

Source: https://github.com/xiph/rnnoise/tree/cdf196b1e9de2f8ff1003328ebf9a4316477429d

The six C translation units used by the upstream library and their headers are
vendored here, including the built-in neural-network weights in `rnn_data.c`.
No model download, network service, or runtime account is required. RNNoise
processes mono 48 kHz audio in 480-sample (10 ms) frames. Samples use the signed
16-bit PCM scale even though the C processing interface takes floats.

Keep `COPYING`, copyright headers, and their notices in binary distributions.
The Android APK includes these notices in `assets/licenses/rnnoise.txt`.
