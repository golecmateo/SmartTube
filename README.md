<p align="center">
  <img src="smarttubetv/src/stbeta/res/mipmap-nodpi/app_banner.png" alt="QuartzTube" width="420" />
</p>

<h1 align="center">QuartzTube</h1>

<p align="center">
  <strong>A fast, lightweight, ad-free YouTube client for Android TV.</strong><br/>
  Forked from SmartTube and rebuilt from the ground up for lower memory usage, lower CPU load, faster startup, and smooth 60 fps navigation on any TV.
</p>

<p align="center">
  <a href="https://github.com/golecmateo/QuartzTube/releases/latest"><strong>Download Latest APK</strong></a> ·
  <a href="#performance-at-a-glance">Performance</a> ·
  <a href="#features">Features</a> ·
  <a href="#how-to-install">How to Install</a> ·
  <a href="docs/ARCHITECTURE.md">Technical Docs & Full Benchmarks</a>
</p>

---

## What Is QuartzTube?

Many Android TVs and streaming sticks only come with 1 GB to 2 GB of RAM and modest processors. Over time, regular YouTube apps can feel sluggish, stutter while scrolling, or take seconds to open.

**QuartzTube** is an open-source fork of [SmartTube](https://github.com/yuliskov/SmartTube) designed to feel instant and effortless on every Android TV, from budget 1 GB living-room TVs to modern 4K HDR streaming boxes. It keeps everything people love about SmartTube while drastically cutting down RAM and CPU usage, polishing the 10-foot TV interface, and adding thoughtful everyday features.

---

## Performance at a Glance

Tested live on the exact same budget **935 MB RAM Android 14 TV** playing the exact same **1080p 60 fps** YouTube video:

| Everyday Experience | Stock SmartTube | Electric Eel | **QuartzTube** |
|---|---:|---:|---:|
| **Memory while browsing** | ~220 MB | 385 MB | **~55 MB** *(~4x to 7x less)* |
| **Memory during 1080p60 video** | 226 MB | 451 MB | **~79 to 80 MB** *(~2.8x to 5.6x less)* |
| **CPU load during 1080p60 video** | 136% | 73% | **~36%** *(3.8x lighter)* |
| **App startup time** | 1.6 sec | 4.1 sec | **~0.8 to 1.0 sec** |
| **Scrolling stutter (jank)** | 15.0% | 19.9% | **3.3%** *(locked 60 fps feel)* |
| **Download size (32-bit TV)** | ~20 MB | 33.4 MB | **17.1 MB** |

Want the full hardware breakdown, per-thread metrics, and engineering details? See **[Technical Documentation & Full Benchmarks](docs/ARCHITECTURE.md)**.

---

## Powered by QuartzEngine

Under the hood, QuartzTube runs **QuartzEngine**, our heavily upgraded built-in video player engine. In plain terms, QuartzEngine makes videos play smoother and use far less battery and processor power:

- **Silky 60 fps playback and steady audio sync:** Automatically filters out choppy TV audio-driver glitches, keeps frame pacing rock-steady, and avoids audible pops when pausing, seeking, or skipping sponsors.
- **Instant short rewinds:** Pressing back 5 seconds plays straight from memory without re-downloading from YouTube.
- **Modern 4K TV ready:** Full support for modern AV1 HDR10/HDR10+, Dolby Vision (with automatic HDR fallback if your TV does not support Dolby Vision), and seamless refresh-rate switching on newer Android TVs.

---

## Features

### Clean, Ad-Free Viewing
- **No video ads & built-in SponsorBlock:** Automatically skips sponsor reads, intros, outros, and reminders with smooth, stall-free jumps. Also supports submitting and voting on SponsorBlock segments right from the player.
- **Return YouTube Dislike & DeArrow:** See real dislike counts and clean, non-clickbait titles/thumbnails.
- **No Google Services required:** Works with or without signing in, and supports multiple accounts (including 1-click settings copy between accounts).

### Modern Living-Room TV Interface
- **Three built-in skins & 12 accent colors:** Switch between Modern Cardless (default), Classic Boxed, and Compact Dense layouts, plus a true Pure OLED Black mode and OLED-safe translucent clock.
- **Custom Home Screen:** Pin Continue Watching, Subscriptions, Watch Later, or your favorite individual channels directly onto Home, and reorder every row freely.
- **Crisp cards & fast browsing:** Clean 4K/8K/HDR badges, fast smooth scrolling, zero-flash sidebar navigation, and instant Back-to-Browse that returns right where you left off without reloading your feed.

### Smart Playback & Audio Controls
- **Quick Toggles menu:** Reach Audio-Only mode, Late-Night Cinema Mode, AI Super-Resolution & AI-Dubbed Video Blocker, SponsorBlock, Frame-Stepping, Music-Only Autoplay, and Feed Filters in one press.
- **Block AI-Upscaled & AI-Dubbed Video:** Automatically skips YouTube's server-upscaled AI Super-Resolution and AI-dubbed picture streams whenever native original video tracks are available.
- **Gentle Sleep Timer Fade-Out:** Smoothly fades out audio and gently dims the screen over the final 30 seconds before pausing and letting your TV sleep (automatically restores full volume and brightness if you press any key).
- **True Audio-Only Mode:** Turns off video decoding completely while displaying cover art, saving around 95% of bandwidth for podcasts and music.
- **Most Replayed heatmap:** Visual wave above the seekbar showing the most replayed parts of a video, plus a 1-press Jump to Peak shortcut.
- **Frame-by-Frame stepping:** Step forward or backward frame-by-frame with Left/Right while paused.
- **Late-Night Cinema Mode & Per-Device Audio Sync:** Gently evens out loud explosions and quiet dialogue, and remembers separate audio-sync delays for your TV speakers, soundbar, and Bluetooth headphones.
- **Dual Subtitles & cleaner captions:** Optional dual-language captions, profanity auto-mute, and TV safe-zone padding.

### Feed Hygiene & Channel Rules
- **Filter out clutter:** Hide Shorts everywhere (without breaking channels that upload both), hide AI-labeled videos, hide videos older than 7/30/180/365 days, hide Home mixes, and 1-click block any word from a video title.
- **Per-Channel Rules:** Long-press any video to lock original audio (stops YouTube AI auto-dubbing), whitelist a channel from SponsorBlock, skip DeArrow, or remember a subtitle language per channel.
- **Interactive Queue & Watch Later cleanup:** Reorder your playback queue on the fly and automatically clear watched videos from Watch Later.

### Phone Companion, Sync & Privacy
- **Built-in LAN Phone Companion:** Open a temporary local webpage from your phone on the same Wi-Fi to type searches, send YouTube links, pick themes, edit blocked words, or download/upload `.zip` settings backups (uses zero memory when closed).
- **Private GitHub Gist Sync:** Optional cross-device settings backup and sync using your own private Gist.
- **Privacy first:** Sign-in QR codes are generated 100% offline on your TV (never sent to external websites), and in-app updates download directly from this GitHub repository.

---

## How to Install

1. Open the [**Latest Release**](https://github.com/golecmateo/QuartzTube/releases/latest) page and download the APK for your TV:
   - **`QuartzTube_..._armeabi-v7a.apk`** (recommended for most Android TVs, Fire TV Sticks, and Chromecast with Google TV)
   - **`QuartzTube_..._arm64-v8a.apk`** (for 64-bit boxes like Nvidia Shield TV Pro and newer Android 12+ TV boxes)
   - **`QuartzTube_..._universal.apk`** (works on any Android TV if you are not sure)
2. Sideload the APK onto your TV using **Downloader**, **Send Files to TV**, a USB drive, or `adb install -r <file>.apk`.
3. Future updates can be installed directly inside the app via **Settings > About > Check for updates**.

---

## Credits & License

QuartzTube is built on top of **[SmartTube](https://github.com/yuliskov/SmartTube)** by [@yuliskov](https://github.com/yuliskov) and the open-source community.  
For developers looking to build from source or read the deep engineering write-up, see **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

Licensed under the [GPL-3.0 License](LICENSE).
