# MAGORA Technical Documentation & Full Benchmarks

This document covers the measured hardware telemetry, monorepo architecture, data structures, and playback engine internals behind **MAGORA** (`app.magora.tv`, `v1.1.0`).

All optimizations are **100% general-purpose**, adapting automatically via `ActivityManager.isLowRamDevice()`, RAM thresholds, CPU feature detection, and Android API level checks. There are no device-specific hacks.

---

## 1. Full Live Hardware Benchmarks

Measured back-to-back on the exact same **935 MB RAM Android 14 TV (quad-core 1.35 GHz ARMv7, Mali-G31 GPU, `armeabi-v7a` APK)** playing the exact same **1080p60 SABR VP9** stream (`LXb3EKWsInQ`):

| Metric | Stock SmartTube (`33.07`) | Electric Eel (`33.07.2`)* | **MAGORA (`v1.1.0`)** | Improvement |
|---|---:|---:|---:|---:|
| **APK Size** (`armeabi-v7a` / `arm64-v8a`) | ~20 MB / ~22 MB | 33.39 MB / 42.09 MB | **15.47 MB / 16.97 MB** *(universal: 25.08 MB)* | 2.16x to 2.48x smaller than EE |
| **Cold Start** (`am start -W`) | 1,639 ms | 4,058 ms | **744 to 842 ms** | 2.2x faster than Stock, 5.5x faster than EE |
| **Browse Idle Memory** (`TOTAL PSS`) | ~220+ MB | 384.7 MB *(96.8 MB zRAM swap)* | **54.9 MB** *(0.63 MB swap)* | 4.0x less than Stock, 7.0x less than EE |
| **Browse Idle CPU** (steady) | 18.32% | 226.6% *(in-process WebView/V8)* | **0.20%** | 91x lower than Stock |
| **Browse View Tree** (`Views`) | ~450+ | 287 *(Playback: 991)* | **91 to 92 Views** *(Playback: 102 Views)* | 3.1x to 9.7x fewer than EE |
| **Browse Scroll Frame Times** (`p50 / p90 / p95`) | 15.02% jank | 30 / 53 / 113 ms (19.86% jank) | **9 / 17 / 18 ms** (3.25% jank, GPU `p50 = 3 ms`) | 6.1x less jank, 3.3x faster p50 than EE |
| **1080p60 Playback Memory** (`TOTAL PSS`) | 225.8 MB | 451.1 MB *(259.8 MB zRAM swap)* | **53.8 MB** *(13.0 MB Native, 9.2 MB Dalvik, 0.94 MB swap)* | 4.2x less than Stock, 8.4x less than EE |
| **Playback GPU Memory** (`GL mtrack`) | ~29 MB | 29.05 MB | **1.86 MB** | 15.6x less GPU RAM than EE |
| **Resident WebView / V8 / Firebase RAM** | ~120+ MB | In-process (`WebViews: 1`, `V8`) | **0 MB** *(isolated `:potoken` / `:js`, 0 Firebase threads)* | 100% reclaimed |
| **1080p60 SABR Playback CPU** (total process) | 135.57% | 72.80% *(6-frame drop burst)* | **36.5% to 38.8%** *(1 core, 0.0% Main UI, 1 `Loader:SabrMuxed` thread)* | 3.5x to 3.7x lower than Stock |
| **Audio Decoder Latency** (`c2.android.*` avg) | ~201 ms | ~201 ms | **52.6 ms** *(0 xruns, Median-of-5 HAL filter)* | 3.8x lower audio latency |
| **1080p60 Display Pacing & Overlay** | N/A | Burst drops (x6) | **Locked 59.5 to 59.94 fps** (`vsyncP99 <= 8.2 ms`), `DEVICE` overlay | Zero steady-state stutter |

*\*Electric Eel `33.07.2` was benchmarked fresh-installed on its default Modern skin (`org.cygnusx1.electriceel.stable`) back-to-back on the exact same TV, network, and 1080p60 `LXb3EKWsInQ` stream.*

---

## 2. Unified Monorepo Structure

MAGORA is structured as a single self-contained Gradle monorepo under the `app.magora` package namespace (zero git submodules required):

```text
MAGORA/
  app/                      # Android TV application shell (:app, app.magora.tv)
  core/
    common/                 # Pure-Java presenters, state management, HomeSnapshotStore, FrameBudgetScheduler
    network/                # Pure-Java OkHttp tuning, SmartDns, S3FifoCache, FibonacciLongSet, BinaryFuse8Filter
    youtube/                # InnerTube, SABR manifest, SwarJsonScanner, PoToken/nsig solvers
    youtube-api/            # Service interfaces & domain models
    updater/                # In-app GitHub release updater
    js-engine/              # Isolated JS runtime wrapper (:js process)
    sharedtests/            # Shared unit test helpers
  player/                   # Vendored high-performance ExoPlayer + SABR engine
    library/core/           # Lock-free codec queues, Kalman VSync PLL, BOLA-E ABR, Opus coalescing
    library/sabr/           # Single-socket SabrMuxedMediaPeriod, UMP decoder, hedged transport
    library/dash/, hls/, ui/
    extensions/okhttp/, leanback/, mediasession/, cronet/
  tv-compat/
    leanback/               # Modded AndroidX Leanback library
    fragment/               # Modded AndroidX Fragment library
    leanbackassistant/      # Android TV home channels & global search provider
  gradle/constants.gradle   # Consolidated SDK & dependency versions
  scripts/                  # Update manifest generator & build helpers
```

---

## 3. Playback Engine (`player/library/core` & `player/library/sabr`)

- **Single-Socket Multiplexed `SabrMuxedMediaPeriod`:** Collapses separate audio and video `ChunkSampleStream` pipelines into ONE `Loader:SabrMuxed` thread, ONE TLS socket, ONE `SabrStream`, and ONE interleaved `VIDEO_AND_AUDIO` POST carrying both tracks, with water-filling audio lead control, pooled 32 KB cross-track FIFO slabs, and zero-network in-buffer seeks.
- **BOLA-E Adaptive Bitrate + Holt Double-Exponential Trend Forecasting (`BolaAbrController` + `HoltThroughputEstimator`):** Combines Lyapunov buffer-based ABR with virtual placeholder startup buffering (Spiteri et al., *IEEE/ACM ToN 2020*) and Holt (1957) level+trend throughput forecasting (`alpha = 0.30, beta = 0.15`, downward-trend protection) to step down proactively ahead of bandwidth collapses.
- **Warm Adaptive Codec Pool (`WarmCodecPool`) & Off-Heap Slab Pool (`DirectBufferPool`):** Retains one flushed adaptive `c2.*` `MediaCodec` across back-to-back video transitions (with a 20 s idle watchdog and strict exclusion of non-adaptive `OMX.*` decoders) for near-zero blackout cuts, alongside a reusable off-heap 64 KB `DirectByteBuffer` slab pool eliminating ART heap copies.
- **Broadcast Audio DSP (`KWeightedLoudnessProcessor` & `AdaptiveSilenceAccelerator`):**
  - `KWeightedLoudnessProcessor` implements ITU-R BS.1770-4 / EBU R128 2-stage Direct Form II Transposed biquad K-weighting (48 kHz + 44.1 kHz coefficients) with a 3-second sliding LUFS ring targeting `-16 LUFS` and a 128-channel learned gain table.
  - `AdaptiveSilenceAccelerator` pairs RMS + zero-crossing-rate voice activity detection with a 4-band Wiener Entropy (Spectral Flatness) music discriminator so silent pauses in podcasts glide smoothly to `1.35x` while music stays locked at `1.0x`.
- **Dual-Stack Happy Eyeballs v2 (`HappyEyeballsSocketFactory`):** Implements RFC 8305 staggered 250 ms IPv6/IPv4 socket racing inside `OkHttpCommons` so broken IPv6 routes never stall initial playback or API calls.
- **Lock-Free SPSC Rings & Off-Thread Enqueue:**
  - `C2AsyncAudioCallback` uses power-of-2 primitive rings with 64-byte L1 cache-line padding (preserved via `app/proguard-rules.pro`), lazy cached shadow cursors, and a persistent `(Build.FINGERPRINT, codecName)` 1.5 s stall watchdog gating API 29+ `c2.*` async video decoding (keeping legacy `OMX.*` safely synchronous).
  - `AsyncCodecBufferEnqueuer` moves `codec.queueInputBuffer()` off `ExoPlayerImplInternal` using a fixed 32-slot pre-allocated `QueueEntry[32]` pool.
  - `Api35BatchInputEnqueuer` binds Android 15 (API 35+) `MediaCodec.queueInputBuffers(int, ArrayDeque<BufferInfo>)` via cached reflection with pooled `BufferInfo[8]`.
- **Zero-JNI Sync OMX & Branchless Hot Loops:**
  - Sync `OMX.*` input buffer array caching (`cachedOmxInputBuffers`, strictly disabled on `c2.*` and async codecs) eliminates 60 JNI `NewDirectByteBuffer` allocations per second.
  - `SampleMetadataQueue` uses a 2,048-slot power-of-2 ring with branchless `& capacityMask` indexing, 64-byte padded wait-free snapshot reads, and branchless binary search in `findSampleBefore()`.
  - `VarintReader.parseUnsignedVarintLength()` and `UMPDecoder.varIntSize()` use single-instruction ARM `CLZ` (`Integer.numberOfLeadingZeros`) instead of multi-branch loops.
  - `SonicAudioProcessor` caches `ShortBuffer` views to eliminate per-packet view allocations at `1.25x` to `2.0x` playback speeds.
- **30 Hz Dual-Frame Burst Pacing & Credit Flow Control:**
  - `MediaCodecVideoRenderer` releases up to 2 ready future-timestamped 60 fps frames into `SurfaceFlinger` per wakeup with 1-shot auto-demotion on any dropped frame, paired with credit-based sync pipeline tracking (`inFlightCount`, `learnedPipelineCap`) and backported `b/263454203` same-VSync frame skip at elevated speeds.
- **Kalman VSync PLL, Median-of-5 Audio Sync & Opus Coalescing:**
  - `VideoFrameReleaseTimeHelper` runs a 2-state Kalman VSync estimator fed by 1 Hz Choreographer callbacks, a `+/-4 ms` pulldown dead-band, and hardware `AudioTrack.setPlaybackRate()` (`+/-0.5%`, 0% Java CPU).
  - `AudioTrackPositionTracker` uses a 9-swap branchless Median-of-5 sorting network to reject sporadic HAL timestamp spikes and seeds cross-seek hardware pipeline latency on Android 14 to 17.
  - `DefaultAudioSink` applies a clickless 3 ms (144-frame at 48 kHz) PCM fade-in ramp after pause/seek/flush, throttles `getPlaybackHeadPosition()` polling (`100 Hz -> 20 Hz`), and uses `PERFORMANCE_MODE_POWER_SAVING` (`DEEP_BUFFER`, API 26+).
  - `OpusSuperPacketPacker` packs up to `6 x 20 ms` (`120 ms`) RFC 6716 Code-3 VBR Opus frames per decode call (`50 Hz -> 8.33 Hz` IPC) and prefers Opus (`itag 251`) over AAC (`itag 140`) for stereo PCM.
- **Back-Buffer, Modern Codecs & Predictive Transport:**
  - Shared-budget 5-second RAM-only back-buffer in `SampleQueue` for instant short rewinds.
  - `PreDecodeNonRefShedder` drops disposable H.264/HEVC non-reference frames pre-decode when lag exceeds `-45 ms` (never touching keyframes or reference frames).
  - Full AV1 (`av01`) 8/10-bit/HDR10/HDR10+ and Dolby Vision `dav1` Profile 10 / Levels 10 to 13 parsing with automatic DV-to-HEVC/AV1/H.264 fallback, API 29+ `hdr10-plus-info` forwarding, API 31+ seamless/QMS `Surface.setFrameRate()`, and `QuartzTunnelingPolicy`.
  - Adaptive EWMA focus-dwell `/player` prefetch (`NextVideoPreStager`), 2D DPAD velocity-cone lookahead, UMP-boundary-aligned `<= 900 KB` `PreStagedGopCache` for autoplay N+1 and RTT-adaptive SponsorBlock pre-skips, `HedgedSabrTransport` tail-latency backup requests + self-gating 4K60 dual-socket probe, and wire-concatenated `SabrRequestTemplate` Protobuf caching.

---

## 4. Data Structures, Memory, Network & UI Architecture

- **Scan-Resistant, Cache-Conscious & Succinct Data Structures (`core/network`, `core/common`, `core/youtube`, `app`):**
  - `VideoIdCodec`: lossless 64-bit Base64url bijection packing every 11-char YouTube video ID (`66 bits`, top 2 bits fixed) into a single primitive `long` with zero heap `String` keys.
  - `FeedDiffReconciler`: surgical keyed in-place row reconciliation (pairing with `HomeSnapshotStore`'s 10-minute SWR TTL and anti-yank focus lock) so live Home updates replace only changed cards without screen flicker or wiping multi-batch shelves.
  - `SegmentIndex`: hybrid cache-conscious Structure-of-Arrays index (`long[] startsMs`, `long[] endsMs`, `byte[] categories`) using an L1-resident linear scan for `N <= 16` and branchless binary search for `N > 16`, backing `SponsorBlockController`.
  - `BitcaskStateLog` & `BinaryPrefsStore`: CRC32-protected append-only binary watch-state log (20-byte records in `VideoStateService`) and atomic binary preference store replacing heavy string-delimiter serialization.
  - `LocalMarkovPrefetcher`: compact 512-byte time-of-day Order-1 Markov transition matrix predicting the next likely Browse section locally on-device.
  - `OklchThumbAccentExtractor`: 144-pixel (12x12) perceptual OKLab/OKLCH chroma extractor painting subtle, color-matched ambient focus glow behind `FlatVideoCardView` thumbnails.
  - `FovealPriorityTracker` & `DualSubtitleComposer`: 8-byte Manhattan-distance Glide priority scheduler prioritizing images nearest the TV cursor, plus a zero-allocation reusable `SpannableStringBuilder` bilingual subtitle stacker.
  - `S3FifoCache` (Yang et al., *ACM SOSP 2023*): scan-resistant 3-queue cache (`Small` / `Main` / `Ghost`) backing `FlatVideoCardView` text layouts so rapid one-pass scrolling cannot evict hot rows.
  - `FibonacciLongSet` (Knuth TAOCP Vol. 3): primitive open-addressed `long[]` set using golden-ratio multiplicative hashing backing `BlockedChannelData` (`0` autoboxed `Long`/`HashMap$Node` objects).
  - `BinaryFuse8Filter` (Graf & Lemire, *ACM JEA 2022*): succinct ~1.23 bytes/key static 8-bit XOR fingerprint filter with 0% false negatives and 3-lookup O(1) queries.
  - `SwarJsonScanner`: 8-byte SWAR structural delimiter scanner paired with a streaming Gson `JsonReader` filter that skips dead InnerTube subtrees (`adPlacements`, `playerAds`, `adSlots`, `loggingDirectives`, `topbar`, `attestation`) before object allocation.
  - `TvMessagesAdapter`: zero-allocation O(V+E) primitive Compressed Sparse Row (CSR) iterative DFS for Reddit-style comment threading.
- **Instant-Paint Cold Start & Frame-Budgeted Rendering (`core/common`, `app`):**
  - `HomeSnapshotStore`: compact (~25 KB) binary stale-while-revalidate Home snapshot keyed per account (12h TTL) so Home paints immediately on cold start while fresh rows stream in quietly.
  - `FrameBudgetScheduler`: 4 ms Choreographer VSync frame-budgeted work slicer preventing large feed batches from dropping scroll frames.
  - `ThumbBitmapRing`: fixed 24-slot `320x180` `RGB_565` bitmap pool cleared on `BrowseActivity.onStop()`.
  - Single-leaf `FlatVideoCardView` (`1` View per card, `0` child Views, off-UI-thread `StaticLayout` shaping, shared `~1 KB` rounded-corner bitmap hardware blits, top-left 4K/8K/HDR badges).
  - Stationary Auto-Accordion Left Rail (`ExtendedHeadersSupportFragment` + `IconHeaderItemPresenter`): physically anchored below the top Search/Profile/Settings orbs via `topMargin` with `FOCUS_SCROLL_ITEM` + `WINDOW_ALIGN_BOTH_EDGE` so items stay stationary when they fit, clip cleanly on overflow, dynamically sync with Sidebar preferences, and support 1-step `SidebarService.swapSections()` reordering inside each group.
  - Shadow-free 2-row Search history pill grid (`HorizontalGridView.setNumRows(2)` with 8 dp vertical and 10 dp horizontal spacing).
- **Process Isolation & Bloat Removal:**
  - Dedicated self-exiting `:potoken` and `:js` helper processes (`0 MB` resident during Browse and Playback).
  - Completely removed Firebase Crashlytics, Google Services (`FirebaseInitProvider` + 3 startup threads), `okhttpprofiler`, `logging-interceptor`, `netcipher`, `commons-io-2.8.0`, `filepicker-lib`, `slidableactivity`, `doubletapplayerview`, `chatkit`, `smoothstreaming`, unused ExoPlayer extensions, and `json-smart`/`org.ow2.asm:asm`.
  - `core/network` and `core/common` are 100% pure Java; `ScreenStateStack` preserves exact Browse/Search/Channel scroll and focus state across fullscreen playback with zero network reloads while keeping `Activities: 1` on low-RAM TVs.
  - ART `.LOS` 16,368 B page-aligned slabs, 6 MB low-RAM allocator cap, curated `app/src/main/baseline-prof.txt`, and R8 Full Mode shrinking.

---

## 5. Building From Source

### Requirements
- JDK 11 (Temurin or OpenJDK)
- Android SDK (`compileSdkVersion` and build-tools matching `gradle.properties`)

### Build & Test Commands

```bash
git clone https://github.com/golecmateo/MAGORA.git
cd MAGORA

# Run unit tests across network, common, and app modules
./gradlew :sharedutils:testDebugUnitTest :common:testStbetaDebugUnitTest :app:testStbetaDebugUnitTest

# Assemble per-ABI split release APKs (MAGORA_<version>_<abi>.apk)
./gradlew :app:assembleStbetaRelease -x lintVitalStbetaRelease
```

### Low-RAM Build Machine Tip (6 to 8 GB Host RAM)

If building on a 6 to 8 GB RAM machine, cap Gradle and Kotlin daemon heaps to avoid OS swap thrashing during R8:

```bash
./gradlew :app:assembleStbetaRelease -x lintVitalStbetaRelease \
  -Dorg.gradle.jvmargs="-Xmx1400m -XX:MaxMetaspaceSize=320m -XX:+UseParallelGC" \
  -Dkotlin.daemon.jvmargs="-Xmx512m" \
  -Dorg.gradle.vfs.watch=false \
  --no-daemon --max-workers=2 --build-cache
```

### Automated CI, Upstream Watch & Releases

- [.github/workflows/CI.yml](../.github/workflows/CI.yml) runs unit tests and release APK assembly on pushes and pull requests.
- [.github/workflows/upstream-watch.yml](../.github/workflows/upstream-watch.yml) monitors upstream YouTube extractor commits daily and generates patch-adaptation checklists automatically.
- Tagging `v*` or running [.github/workflows/release.yml](../.github/workflows/release.yml) builds signed split APKs, generates `magora.json` and `SHA256SUMS.txt`, and publishes a GitHub Release automatically.
