# QuartzTube Technical Documentation & Full Benchmarks

This document covers the measured hardware telemetry, memory/CPU architecture, and **QuartzEngine** playback core internals behind **QuartzTube**.

All optimizations are **100% general-purpose**, adapting automatically via `ActivityManager.isLowRamDevice()`, RAM thresholds, CPU feature detection, and Android API level checks. There are no device-specific hacks.

---

## 1. Full Live Hardware Benchmarks

Measured back-to-back on the exact same **935 MB RAM Android 14 TV (quad-core 1.35 GHz ARMv7, Mali-G31 GPU, `armeabi-v7a` APK)** playing the exact same **1080p60 SABR VP9** stream (`LXb3EKWsInQ`):

| Metric | Stock SmartTube (`33.07`) | Electric Eel (`33.07.2`)* | **QuartzTube (`QuartzEngine`)** | Improvement |
|---|---:|---:|---:|---:|
| **APK Size** (`armeabi-v7a` / `arm64-v8a`) | ~20 MB / ~22 MB | 33.39 MB / 42.09 MB | **17.13 MB / 18.62 MB** *(universal: 26.73 MB)* | 1.95x to 2.26x smaller than EE |
| **Cold Start** (`am start -W`) | 1,639 ms | 4,058 ms | **789 to 1,051 ms** | 1.6x to 2x faster than Stock, ~4x faster than EE |
| **Browse Idle Memory** (`TOTAL PSS`) | ~220+ MB | 384.7 MB *(96.8 MB zRAM swap)* | **53.5 to 64.7 MB** *(0.66 to 0.73 MB swap)* | 3.4x to 4x less than Stock, ~6x to 7x less than EE |
| **Browse Idle CPU** (steady) | 18.32% | 226.6% *(in-process WebView/V8)* | **0.20%** | 91x lower than Stock |
| **Browse View Tree** (`Views`) | ~450+ | 287 *(Playback: 991)* | **101 Views** *(Playback: 117 Views)* | 8.5x to 9.8x fewer than EE |
| **Browse Scroll Frame Times** (`p50 / p90 / p95`) | 15.02% jank | 30 / 53 / 113 ms (19.86% jank) | **9 / 17 / 18 ms** (3.25% jank, GPU `p50 = 3 ms`) | 6.1x less jank, 3.3x faster p50 than EE |
| **1080p60 Playback Memory** (`TOTAL PSS`) | 225.8 MB | 451.1 MB *(259.8 MB zRAM swap)* | **78.5 to 80.1 MB** *(0.87 MB swap)* | 2.8x less than Stock, 5.6x less than EE |
| **Playback GPU Memory** (`Graphics`) | ~29 MB | 29.05 MB | **1.90 to 5.91 MB** | 4.9x to 15x less GPU RAM than EE |
| **System Media Daemons** (`media.codec` + `swcodec`) | N/A | N/A | **9.73 MB + 5.74 MB** | -2.79 MB vs. pre-QuartzEngine |
| **Resident WebView / V8 / Cronet RAM** | ~120+ MB | In-process (`WebViews: 1`, `V8`) | **0 MB** *(self-exiting `:potoken` & `:js` processes)* | 100% reclaimed |
| **1080p60 SABR Playback CPU** (total process) | 135.57% | 72.80% *(6-frame drop burst)* | **35.7% to 36.6%** *(1 core, 0.0% Main UI CPU)* | 3.8x lower than Stock, ~2x lower than EE |
| **Audio Decoder Latency** (`c2.android.*` avg) | ~201 ms | ~201 ms | **52.6 ms** *(0 xruns, Median-of-5 HAL filter)* | 3.8x lower audio latency |
| **1080p60 Display Pacing & Overlay** | N/A | Burst drops (x6) | **Locked 59.94 fps** (`vsyncP99 <= 8.2 ms`), `DEVICE` overlay | Zero steady-state stutter |

*\*Electric Eel `33.07.2` was benchmarked fresh-installed on its default Modern skin (`org.cygnusx1.electriceel.stable`) back-to-back on the exact same TV, network, and 1080p60 `LXb3EKWsInQ` stream.*

### QuartzEngine Telemetry Snapshot (Live on 935 MB TV, 4,035 Frames)

```text
QuartzEngine[vsyncP99<=8192us(n=4035), bursts30Hz=284, omxBufHits=2843, halOutliers=18, backBufHits=0, nonRefShed=0, sabrHdrHits=988, sabrTplHits=13, hedgeWins=0, preSurfHits=2, fastSeeks=0, api35Batch=0, asyncVid=false, resample=1.0]
```

- **Cold Video Click to First Decoded Frame (TTFF):** `3,394 ms` down to **`2,042 ms`** (`-1,352 ms`, **40% faster** via Pre-Surface SABR Ignition overlapping `/player` RTT directly underneath `PlaybackActivity` startup).
- **Dalvik `.Heap` during 1080p60 playback:** `5.22 MB` down to **`3.83 to 3.99 MB`** (`-24% to -27%`).
- **Video `MediaCodec_loop #1` & `HwBinder` CPU:** `MediaCodec_loop #1` dropped `7.6%` to `5.1%`; `HwBinder` dropped `5.1%` to `2.5%`.
- **Zero-JNI OMX input cache hits:** `2,843` avoided `NewDirectByteBuffer` JNI allocations on `OMX.MS.VP9.Decoder`.
- **Direct SABR Header Table & Static-Prefix Protobuf hits:** `988` O(1) `Segment[64]` array lookups and `13` cached wire-concatenated Protobuf templates.
- **HAL timestamp glitches rejected:** `18` to `23` sporadic `> 15 ms` audio HAL spikes rejected with zero AV sync perturbation.

---

## 2. QuartzEngine Playback Core (`exoplayer-amzn-2.10.6/library/core`)

- **Mechanical-Sympathy Lock-Free SPSC Rings & Off-Thread Enqueue:**
  - `C2AsyncAudioCallback` uses power-of-2 primitive ring arrays with 64-byte L1 cache-line padding (`protected long p0..p7`, `q0..q7`, `r0..r7`, preserved by `-keepclassmembers` in `smarttubetv/proguard-rules.pro`), JCTools lazy cached shadow cursors (`cachedWriteSeq` / `cachedReadSeq`), and a persistent `(Build.FINGERPRINT, codecName)` 1.5 s stall watchdog gating API 29+ `c2.*` async video decoding (leaving legacy `OMX.*` safely synchronous).
  - `AsyncCodecBufferEnqueuer` moves `codec.queueInputBuffer()` off `ExoPlayerImplInternal` using a fixed 32-slot pre-allocated `QueueEntry[32]` ring pool.
  - `Api35BatchInputEnqueuer` binds Android 15 (API 35+) `MediaCodec.queueInputBuffers(int, ArrayDeque<BufferInfo>)` via cached reflection with pre-allocated `BufferInfo[8]` pooling.
- **Zero-JNI Sync OMX & Branchless Hot Loops:**
  - Sync `OMX.*` input buffer array caching (`cachedOmxInputBuffers`, strictly disabled on `c2.*` and async codecs) eliminates 60 JNI `NewDirectByteBuffer` allocations per second.
  - `SampleMetadataQueue` uses a 2,048-slot power-of-2 ring with branchless `& capacityMask` indexing, 64-byte padded wait-free snapshot reads (`hasNextSample()`, `getLargestQueuedTimestampUs()`, `isLastSampleQueued()`), and branchless binary search in `findSampleBefore()`.
  - `VarintReader.parseUnsignedVarintLength()` uses a single-instruction ARM `CLZ` (`Integer.numberOfLeadingZeros(b) - 23`) instead of an 8-branch loop.
  - `SonicAudioProcessor` caches `ShortBuffer` input views to prevent per-packet view allocations at `1.25x` to `2.0x` playback speeds.
- **30 Hz Dual-Frame Burst Pacing & RDMA Credit Flow Control:**
  - `MediaCodecVideoRenderer` releases up to 2 ready future-timestamped 60 fps frames into `SurfaceFlinger` per wakeup (halving wakeups from 60 Hz to ~30 Hz), with 1-shot auto-demotion to single-frame pacing on any dropped frame.
  - RDMA credit-based sync pipeline tracking (`inFlightCount`, `learnedPipelineCap`) eliminates redundant failing `dequeue*(0) -> -1` futex IPCs.
  - Backported `b/263454203` same-VSync frame skip at `1.25x` to `2.0x` playback speeds.
- **Kalman VSync PLL, Median-of-5 Audio Sync & Opus Coalescing:**
  - `VideoFrameReleaseTimeHelper` runs a 2-state Kalman VSync estimator fed by 1 Hz Choreographer callbacks, a `+/-4 ms` pulldown hysteresis dead-band, and `display-resample` ratio calculation driving hardware `AudioTrack.setPlaybackRate()` (`+/-0.5%`, 0% Sonic CPU).
  - `AudioTrackPositionTracker` applies a 9-swap branchless Median-of-5 sorting network to reject sporadic HAL timestamp spikes and seeds cross-seek hardware pipeline latency on Android 14 to 17 where hidden `AudioTrack.getLatency()` reflection is blocked.
  - `DefaultAudioSink` applies a clickless 3 ms (144-frame at 48 kHz) PCM fade-in ramp after pause/seek/flush (handling read-only Codec2 `DirectByteBuffer`s via a reusable scratch buffer), throttles `getPlaybackHeadPosition()` polling (`100 Hz -> 20 Hz`), and uses `PERFORMANCE_MODE_POWER_SAVING` (`DEEP_BUFFER`, API 26+).
  - `OpusSuperPacketPacker` packs up to `6 x 20 ms` (`120 ms`) RFC 6716 Code-3 VBR Opus frames per decode call (`50 Hz -> 8.33 Hz` IPC) and prefers Opus (`itag 251`) over AAC (`itag 140`) for stereo PCM.
  - `c2.android.inproc.*` promotion prioritizes Mainline in-process audio decoders when present.
- **Back-Buffer, Modern Codecs & Control Theory:**
  - `SampleQueue` retains a shared-budget 5-second back-buffer behind the read head when allocator usage is below the low-RAM pressure ceiling, enabling zero-network RAM-only short rewinds.
  - `PreDecodeNonRefShedder` inspects 1 to 2 NAL header bytes to drop strictly disposable H.264/HEVC non-reference frames when decoder lag exceeds `-45 ms` (disengaging above `-15 ms`, never dropping keyframes or reference frames).
  - `MediaCodecUtil` implements Media3's AV1 (`av01`) 8-bit/10-bit/HDR10/HDR10+ profile and level parser, Dolby Vision `dav1` Profile 10 and Levels 10 to 13, and `getAlternativeCodecMimeType()` automatic DV to HEVC/AV1/H.264 fallback. `MediaCodecVideoRenderer` forwards `hdr10-plus-info` on API 29+.
  - API 31+ seamless/QMS `Surface.setFrameRate(..., CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)` with automatic 60 Hz restore on pause/stop, plus `QuartzTunnelingPolicy` (API 30+ `FEATURE_TunneledPlayback`, API 33+ `tunnel-peek`, 2.5 s render watchdog).
  - `BolaAbrController` (Lyapunov buffer-based ABR, Spiteri et al., IEEE INFOCOM 2016), `QuartzLiveSpeedControl` (3-tier live-edge feedback controller), and `QuartzTelemetryRing` (128-byte branchless `CLZ` histogram).
- **QuartzSABR Transport & Pre-Surface Continuity (`library/sabr`, `extensions/okhttp`, `common`):**
  - **Pre-Surface Ignition & Net-Zero-RAM First-GOP Pre-Buffer:** `PlaybackPresenter.openVideo()` immediately fires `NextVideoPreStager.igniteEarlyFormatInfo()` into a 1-slot `ReplaySubject` + async SABR CDN DNS warm-up BEFORE `PlaybackActivity` inflates `SurfaceView`, overlapping Activity startup directly underneath `/player` network RTT (`-1,352 ms` / `40%` faster cold TTFF). During the final 12 s draining tail of Video N, `NextVideoPreStager` warms a reusable TLS 1.3 socket on the upcoming SABR host and stages up to `900 KB` of direct/DASH first-GOP bytes in `PreStagedGopCache` (auto-evicted on consume or memory trim for zero net peak RAM).
  - **Zero-Alloc UMP & SABR Wire Path:** 1-cycle ARM `CLZ` branchless `UMPDecoder.varIntSize()` with single bulk `readFully()`, direct-indexed `Segment[64]` fast header table in `SabrProcessor`, cached `poToken` `ByteString` (eliminates per-POST Base64 decode), wire-concatenated static-prefix Protobuf `SabrRequestTemplate`, cached `HttpUrl` in `OkHttpDataSource`, and `MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES` in `SabrMatroskaAdapter`.
  - **Tail-at-Scale Hedged Transport & Live Muxed Session Coordinator:** `HedgedSabrTransport` arms a clamped `max(350 ms, 2.5 * emaTtfbMs)` tied backup POST on stalled SABR edges (0 extra sockets on fast path) plus a self-gating 4K60 dual-socket probe (`#6700`); `SabrMuxedSessionCoordinator` is wired live across `SabrMediaPeriod` and `DefaultSabrChunkSource` to throttle audio lead beyond `videoBufferedUs + 5 s` (preventing audio from starving video under the 6 MB low-RAM allocator cap); `ExoPlayerController` applies intent-aware `+/-1.5 s` keyframe-snap `SeekParameters` for casual seeks while preserving `SeekParameters.EXACT` for short/SponsorBlock jumps.
  - **AI Video Variant Blocker & Telemetry HUD:** `SabrManifestParser` and `DashManifestParser2` skip YouTube server-upscaled `isSr` and AI-dubbed `isDubPicture` video streams whenever native tracks exist (toggleable in Quick Toggles); `DebugInfoManager` renders a zero-alloc 1 Hz `QuartzEngine` telemetry line strictly when Stats is toggled ON; `SleepTimerFadeController` runs at 0% CPU until the final 30 s, then smoothly ramps volume (quadratic curve) and window brightness before pausing and restoring defaults.
  - **Dead Phone-Era Module Removal:** Stripped `:slidableactivity`, `:doubletapplayerview`, and `:chatkit` (replaced with lightweight AndroidX `TvMessagesAdapter`), shrinking the `armeabi-v7a` APK to `17.13 MB` and cutting Playback Views to `117`.

---

## 3. Memory, Network & UI Architecture

- **Process Isolation (`:potoken`, `:js`):** BotGuard PoToken minting and JS nsig solving execute in dedicated helper processes that self-exit on completion (`0 MB` resident during Browse and Playback).
- **Networking (`SharedModules` & `MediaServiceCore`):** Removed bundled `cronet-embedded` native `.so` libraries; tuned OkHttp with `TCP_NODELAY`, `256 KB` `SO_RCVBUF`, trimmed idle pools, 2 KB stale-while-revalidate `SmartDns` cache with IP family memory and negative dead-edge caching, and adaptive ChaCha20-Poly1305 TLS preference on ARM CPUs lacking hardware AES-CE.
- **Single-Leaf `FlatVideoCardView`:** Replaces Leanback's 7-View `ImageCardView` with 1 leaf View (`0` child Views, `0` XML inflation, off-UI-thread `StaticLayout` pre-shaping into a 160-entry LRU cache cleared on `onStop()`, shared pre-rasterized `~1 KB` rounded-corner bitmap hardware blits, top-left 4K/8K/HDR micro-badges, `RGB_565` `mqdefault.webp` thumbnails with `DiskCacheStrategy.DATA`, and `260 ms` sidebar debounce).
- **Single-Activity Low-RAM `ScreenStateStack`:** Snapshots pure-Java feed models and finishes hidden full-screen Activities (`BrowseActivity`, `SearchTagsActivity`, `ChannelActivity`, `ChannelUploadsActivity`) when entering fullscreen playback, restoring exact scroll/focus state on Back with 0 network reloads. Deferred `/next` playback suggestions stay pure-Java (`~30 KB`) until the HUD opens.
- **ART `.LOS` Alignment & R8 Full Mode:** `16,368 B` (`4 x 4 KiB`) ART Large Object Space slabs, 6 MB low-RAM buffer cap, 16-slot intrusive `AllocationNode` free-list, low-RAM OMX `KEY_MAX_INPUT_SIZE` clamping (`1.56 MB -> 512 KB` at 1080p), curated `baseline-prof.txt`, R8 Full Mode shrinking, and stripped release `Assertions`.
- **Upstream Reliability & Security Fixes:** Offline pure-Java ISO/IEC 18004 QR generator (no external `api.qrserver.com` calls), crash-safe 16 KB atomic `FileHelpers` writes (`#6355`), `keyboard|keyboardHidden|navigation` Bluetooth remote sleep/wake fix (`#6518`), `O(1)` `WeakHashSet` (`#6419`), `RingLongSet` pagination loop guard (`#6630`), `LiveChat`/`Lounge` offline backoff (`MediaServiceCore#77/#82`), `VolumeBooster` 5.1 passthrough detach (`#6258`), `FragmentedMp4Extractor` signed 64-bit `tfdt`, and `SimpleSubtitleDecoder` 0-byte TTML guard (`#6281`).

---

## 4. Building From Source

### Requirements
- JDK 17 (Temurin or OpenJDK)
- Android SDK (`compileSdkVersion` and build-tools matching `gradle.properties`)

### Build & Test Commands

```bash
git clone --recursive https://github.com/golecmateo/QuartzTube.git
cd QuartzTube

# Run unit tests across sharedutils, common (including Phase N/O/P suites), and smarttubetv
./gradlew :sharedutils:testDebugUnitTest :common:testStbetaDebugUnitTest :smarttubetv:testStbetaDebugUnitTest

# Assemble per-ABI split release APKs (QuartzTube_<version>_<abi>.apk)
./gradlew :smarttubetv:assembleStbetaRelease -x lintVitalStbetaRelease
```

### Low-RAM Build Machine Tip (6 to 8 GB Host RAM)

If building on a 6 to 8 GB RAM machine, cap Gradle and Kotlin daemon heaps to avoid OS swap thrashing during R8:

```bash
./gradlew :smarttubetv:assembleStbetaRelease \
  -Dorg.gradle.jvmargs="-Xmx1400m -XX:MaxMetaspaceSize=320m -XX:+UseParallelGC" \
  -Dkotlin.daemon.jvmargs="-Xmx512m" \
  -Dorg.gradle.vfs.watch=false \
  --no-daemon --max-workers=2 --build-cache
```

### Automated CI Releases

Tagging `v*` or running the manual workflow dispatch in [.github/workflows/release.yml](../.github/workflows/release.yml) runs all unit tests, builds signed split APKs, generates `quartztube.json` and `SHA256SUMS.txt`, and publishes a GitHub Release automatically.
