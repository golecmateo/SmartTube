<p align="center">
  <img src="app/src/stbeta/res/mipmap-nodpi/app_banner.png" alt="MAGORA" width="420" />
</p>

<h1 align="center">MAGORA</h1>

<p align="center">
  <strong>A fast, lightweight, ad-free YouTube client for Android TV.</strong><br/>
  Built for ultra-low memory usage, low CPU load, calm living-room navigation, and smooth 60 fps playback on any TV.
</p>

<p align="center">
  <a href="https://golecmateo.github.io/MAGORA"><strong>Website</strong></a> ·
  <a href="https://github.com/golecmateo/MAGORA/releases/latest"><strong>Download Latest APK (v1.1.0)</strong></a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#performance-at-a-glance">Performance</a> ·
  <a href="#features">Features</a> ·
  <a href="docs/ARCHITECTURE.md">Technical Docs & Full Benchmarks</a>
</p>

---

## What Is MAGORA?

Many Android TVs and streaming sticks ship with only 1 GB to 2 GB of RAM and modest processors. Over time, regular TV video apps can feel sluggish, stutter while scrolling, or bury everyday actions behind walls of menus.

**MAGORA** is an open-source fork of [SmartTube](https://github.com/yuliskov/SmartTube) engineered to feel instant, cohesive, and effortless on every Android TV, from budget 1 GB living-room TVs to modern 4K HDR streaming boxes. It keeps the power features people love while dramatically cutting RAM and CPU usage, removing unused background telemetry/Firebase services, and rethinking the entire 10-foot TV interface from the ground up.

---

## Screenshots

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/browse_home.png" alt="MAGORA Home screen with ambient focus glow" width="100%" /><br/>
      <sub><strong>Home Screen:</strong> Calm full-bleed rows, crisp 4K HDR badges, white focus rings, and subtle color-matched ambient glow.</sub>
    </td>
    <td width="50%">
      <img src="docs/screenshots/discover_rail.png" alt="MAGORA Stationary Auto-Accordion Left Rail" width="100%" /><br/>
      <sub><strong>Auto-Accordion Left Rail:</strong> Stationary sidebar with expandable Discover & My Library groups, persistent top orbs, and 2-click switching from any scroll depth.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/player_hud.png" alt="MAGORA Player HUD with inline pill counts and Most Replayed wave" width="100%" /><br/>
      <sub><strong>Player HUD:</strong> Bold title hierarchy, inline Like/Dislike/Comment counts, Most Replayed waveform, and decluttered controls.</sub>
    </td>
    <td width="50%">
      <img src="docs/screenshots/settings.png" alt="MAGORA Consolidated Settings screen" width="100%" /><br/>
      <sub><strong>Consolidated Settings:</strong> Full-width instant search bar above a clean 9-category grid.</sub>
    </td>
  </tr>
</table>

---

## Performance at a Glance

Tested live on the exact same budget **935 MB RAM Android 14 TV** playing the exact same **1080p 60 fps** YouTube video:

| Everyday Experience | Stock SmartTube | Electric Eel | **MAGORA (v1.1.0)** |
|---|---:|---:|---:|
| **Memory while browsing** | ~220 MB | 385 MB | **54.9 MB** *(~4x less than Stock, 7x less than EE)* |
| **Memory during 1080p60 video** | 226 MB | 451 MB | **53.8 MB** *(4.2x less than Stock, 8.4x less than EE)* |
| **GPU memory during playback** | ~29 MB | 29.1 MB | **1.86 MB** *(15.6x less than EE)* |
| **CPU load during 1080p60 video** | 136% | 73% | **36% to 39%** *(~3.6x lighter)* |
| **App startup time** | 1.6 sec | 4.1 sec | **0.74 to 0.84 sec** *(~5x faster than EE)* |
| **Scrolling stutter (jank)** | 15.0% | 19.9% | **3.3%** *(locked 60 fps feel)* |
| **Download size (32-bit TV)** | ~20 MB | 33.4 MB | **15.5 MB** |

Want the full hardware breakdown, per-thread metrics, monorepo layout, and engineering details? See **[Technical Documentation & Full Benchmarks](docs/ARCHITECTURE.md)**.

---

## Smooth Playback Engine

Under the hood, MAGORA runs a heavily upgraded built-in playback engine designed to keep video fluid while using far less memory and processor power:

- **Single-socket multiplexed streaming & predictive starts:** Streams video and audio interleaved over one connection, warms the next video as you read its title on Browse, and pre-stages autoplay and SponsorBlock post-skip segments in memory for near-instant transitions.
- **Zero-blackout video switching & faster connections:** Reuses warm hardware decoders across compatible videos on modern TV boxes and races dual-stack IPv4/IPv6 connections cleanly so slow networks never stall startup.
- **Flicker-free Home & smooth adaptive quality:** Paints your last Home screen immediately on cold launch, updates changed cards surgically without jarring page reloads, and predicts bandwidth trends to prevent mid-video stalls.
- **Broadcast-grade audio & steady 60 fps sync:** Levels volume automatically across loud and quiet channels (remembering each channel's volume), accelerates silent pauses in podcasts without speeding up music, filters out choppy TV audio-driver glitches, and avoids audible pops when pausing, seeking, or skipping sponsors.
- **Instant short rewinds:** Pressing back 5 seconds plays straight from memory without re-downloading from YouTube.
- **Modern 4K TV ready:** Supports modern AV1 HDR10/HDR10+, Dolby Vision (with automatic HDR fallback if your TV does not support Dolby Vision), and seamless refresh-rate switching on newer Android TVs.

---

## Features

### Unified 10-Foot Living-Room Interface
- **Stationary Auto-Accordion Left Rail:** Starts as 4 calm items (**Home**, **Discover**, **My Library**, **Settings**) locked beneath persistent top Search, Profile, and Settings orbs. Expanding **Discover** or **My Library** automatically collapses the other group, lets you switch sibling categories from row 500 in 2 clicks (`Left` + `Up/Down`), syncs dynamically with **Settings > Appearance > Sidebar** checkboxes, and supports long-press **Move up / Move down** reordering right inside each group.
- **Cohesive matte-graphite design & ambient cinema glow:** Uniform rounded drawers, crisp circular focus rings on all top-bar icons, subtle color-matched OKLCH ambient glow around focused thumbnails, three card skins, 12 accent colors, and an optional Pure OLED Black canvas.
- **Tight 2-row Search history & full-width Settings search:** Recent search history pills sit in a compact 2-row grid with clock icons and crisp cobalt focus outlines; Settings features a full-width search bar above a consolidated 9-category grid and returns straight to your previous section on Back.
- **Scannable icon-led context menus:** Long-press any video to see concise, icon-led quick actions and clean **Playlists**, **Channel options**, and **More options** submenus instead of a 20-line wall of text.
- **Clean Player HUD & Reddit-style threaded comments:** Bold title + channel avatar/views/date header, inline pill counts right on Like, Dislike, and Comment buttons, a decluttered control bar with a `More` overflow sheet, dual stacked subtitles, and threaded comment cards with clean monochrome icons and reply indentation.
- **Custom Home Screen & zero-reload Back:** Pin Continue Watching, Subscriptions, Watch Later, or favorite channels directly onto Home, reorder rows freely, and press Back from any video right to the exact card you left without reloading the page.

### Clean, Ad-Free Viewing
- **No video ads & built-in SponsorBlock:** Automatically skips sponsor reads, intros, outros, and reminders with smooth, stall-free jumps, plus in-player segment voting and submission.
- **Return YouTube Dislike & DeArrow:** Real dislike counts and clean, non-clickbait titles and thumbnails.
- **No Google Services or Firebase required:** Zero Google Play Services or Firebase Crashlytics background threads. Works with or without signing in, and supports multiple accounts (including 1-click settings copy between accounts).

### Smart Playback & Audio Controls
- **Quick Toggles menu:** Reach Audio-Only mode, Loudness Normalization (-16 LUFS), Smart Silence Accelerator, Late-Night Cinema Mode, Ambient Focus Glow, AI Super-Resolution & AI-Dubbed Video Blocker, SponsorBlock, Frame-Stepping, Music-Only Autoplay, and Feed Filters in one press.
- **Block AI-Upscaled & AI-Dubbed Video:** Automatically skips YouTube's server-upscaled AI Super-Resolution and AI-dubbed picture streams whenever native original video tracks are available.
- **Gentle Sleep Timer Fade-Out:** Smoothly fades out audio and dims the screen over the final 30 seconds before pausing and letting your TV sleep.
- **True Audio-Only Mode:** Turns off video decoding completely while displaying cover art, saving around 95% of bandwidth for podcasts and music.
- **Most Replayed heatmap & Frame-by-Frame stepping:** Visual wave above the seekbar with a 1-press Jump to Peak shortcut, plus Left/Right frame stepping when paused.
- **Late-Night Cinema Mode & Per-Device Audio Sync:** Evens out loud explosions and quiet dialogue, and remembers separate audio delays for TV speakers, soundbars, and Bluetooth headphones.

### Feed Hygiene, Companion & Privacy
- **Filter out clutter:** Hide Shorts everywhere, hide AI-labeled videos, hide old videos, hide Home mixes, manage blocked channels easily, and 1-click block any word from a video title.
- **Per-Channel Rules:** Lock original audio (stops YouTube AI auto-dubbing), whitelist a channel from SponsorBlock, skip DeArrow, or remember subtitles per channel.
- **Built-in LAN Phone Companion & Private Gist Sync:** Optional temporary local webpage on your Wi-Fi for typing searches, sending links, picking themes, or managing backups (zero memory when closed), plus optional private GitHub Gist sync.
- **Privacy first:** Sign-in QR codes are generated 100% offline on your TV, and in-app updates download directly from this GitHub repository.

---

## How to Install

1. Open the [**Latest Release**](https://github.com/golecmateo/MAGORA/releases/latest) page and download the APK for your TV:
   - **`MAGORA_1.1.0_armeabi-v7a.apk`** (recommended for most Android TVs, Fire TV Sticks, and Chromecast with Google TV)
   - **`MAGORA_1.1.0_arm64-v8a.apk`** (for 64-bit boxes like Nvidia Shield TV Pro and newer Android 12+ TV boxes)
   - **`MAGORA_1.1.0_universal.apk`** (works on any Android TV if you are not sure)
2. Sideload the APK onto your TV using **Downloader**, **Send Files to TV**, a USB drive, or `adb install -r <file>.apk`.
   - MAGORA uses its own standalone package ID (`app.magora.tv`), so it installs cleanly without conflicting with other TV apps.
3. Future updates can be installed directly inside the app via **Settings > About > Check for updates**.

---

## Credits & License

MAGORA is built on top of **[SmartTube](https://github.com/yuliskov/SmartTube)** by [@yuliskov](https://github.com/yuliskov) and the open-source community.  
For developers looking to build from source or read the deep engineering write-up, see **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

Licensed under the [GPL-3.0 License](LICENSE).
