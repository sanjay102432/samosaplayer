# Samosa Player

An original Android media-player app (package `com.samosa.player`). No paywalls,
no ad SDKs, no copied assets — every feature is implemented from open-source
libraries and Android platform APIs.

## Download

**[Download the latest APK →](https://github.com/sanjay102432/samosaplayer/releases/latest)**

- Latest release: **v1.0.2** (versionCode 3), Android 8.0+ (API 26), `arm64-v8a` and `x86_64`.
- File: `SamosaPlayer-v1.0.2.apk` (~156 MB). Signed with the project's release key (APK Signature Scheme v2/v3).
- Install: open the APK on your device and allow installs from unknown sources when prompted.

The APK is attached to the GitHub Release rather than committed to the repository
because it is larger than GitHub's 100 MB file limit.

## Features in this build

| Area | What it does |
|---|---|
| Video library | Lists device videos from `MediaStore` with duration/size, tap to play |
| Music library | Lists device audio from `MediaStore`, plays in background; optional minimum-duration filter and WhatsApp voice-note filtering |
| Playback | Media3 / ExoPlayer with MediaSessionService (notification + lock-screen controls) |
| Formats | Local files plus HLS (`.m3u8`), DASH (`.mpd`), RTSP/RTMP network streams |
| Stream by link | Paste/open any `http(s)`, `rtsp`, `rtmp` URL in the player |
| Open from other apps | Registers as a handler for `video/*`, `audio/*` and web/stream links |
| Picture-in-Picture | Video playback continues in PiP when you leave the app |
| Player tools | Playback speed 0.25x–4x, aspect Fit/Stretch/Crop, sleep timer (off/end of video/10/20/30/60/custom minutes), A-B repeat, bookmarks, screenshot capture, media properties/info, issue report |
| Subtitles | External subtitle loading, track/audio-track selection, preferred subtitle and audio language, subtitle style (size/color/outline/background/position) and subtitle delay (0–5 s forward) |
| Decoder preference | Choose default / hardware / software decoders in Settings (applies to the next playback start) |
| Equalizer | 5-band hardware equalizer dialog (via ExoPlayer audio session id) |
| Visual enhancer | Brightness, contrast, saturation, presets (Cinema/Vivid/Soft/Custom) and hue; colour-blind correction filters (Red-Green, Green-Red, Blue-Yellow) |
| Gestures | Tap-ratio seek regions, double-tap seek, long-press speed, brightness/volume swipe, vibration toggle |
| In-app browser | WebView browser with address bar, tabs, incognito mode, editable/deletable bookmarks, persistent history, custom homepage and user-agent |
| IPTV playlists | Add M3U/M3U8 playlist URLs, browse channels, play streams or copy stream URLs |
| Media sniffing | Detects `.m3u8`, `.mpd`, `.mp4`, `.webm`, `.mkv`, `.mp3`, `.m4a`, `.aac` while browsing |
| Play from browser | Send any detected media straight to the player |
| Downloads | Download direct media files with Android `DownloadManager`; list/open finished files |
| Download from link | Paste a direct media URL on the Downloads tab |
| Video to audio | Extract the embedded audio track to `Music/SamosaPlayer` as M4A, or re-encode to MP3 192 kbps with bundled FFmpeg (progress + cancel) |
| Status Saver | Lists WhatsApp / WhatsApp Business status images and videos from `.Statuses` folders; view, save to gallery, or share |
| Cleaner | Cleans cache, empty folders, large videos, duplicate videos and videos already in watch history (move to Trash) |
| Widgets | Home-screen widgets: Mini 2x1, Standard 4x1, Search 4x2, Library 3x3 (pin from the Widgets screen) |
| Themes | System/light/dark mode plus accent palettes (Green, Purple, Teal, Pink, Orange, Blue, Classic, Ocean, Forest, Sunset, Rose, Mono, Violet) and a custom hex accent |

## Not in this build (honest scope)

- **Casting** (Chromecast / DLNA) — needs the Google Cast SDK + receiver app id,
  or a DLNA/SSDP implementation. Not wired up yet.
- **HLS/DASH download + merge** — streams play, but segment downloading and
  remuxing are not implemented (would need a muxer pipeline).
- **Site-specific extractors** (YouTube etc.) and DRM/paywall bypass — intentionally
  not included.
- **AI / auto-translated subtitles** — only manual external subtitle loading and
  subtitle styling/delay are provided.
- **Video cropping editor** — not implemented.
- Vocal reduction is a best-effort stereo effect, not AI stem separation; centered
  instruments may also be reduced, and mono audio is unchanged.
- Colour-blind correction is a matrix approximation, not a calibrated medical filter.
- Subtitle delay only supports positive values (delaying subtitles); negative delay
  is not implemented.
- Custom hex accent colours are applied via the closest named accent palette overlay.

## Build

Requirements: JDK 17, Android SDK with platform 36 and build-tools 36.

```powershell
cd D:\SAMOSA_TOOLS\SamosaPlayer
.\gradlew.bat assembleDebug --offline
```

The FFmpeg AAR used for MP3 conversion is resolved from the local offline Maven
repository `D:/SAMOSA_TOOLS/offline-maven` (see `settings.gradle.kts`). Native
libraries are limited to `arm64-v8a` and `x86_64`, which makes the APK larger
(FFmpeg ships roughly 34 MB of native libraries per ABI).

APK output:

```
app\build\outputs\apk\debug\app-debug.apk
```

The debug APK is signed with the standard debug keystore, so it can be sideloaded
directly. The device must allow USB/unknown-source installs.

For a release build:

```powershell
.\gradlew.bat assembleRelease --offline
```

This produces an unsigned `app\build\outputs\apk\release\app-release-unsigned.apk`.
The published release APK is zipaligned and signed with `apksigner` using the
project's release keystore (kept outside the repository — the keystore and its
passwords are never committed; see `.gitignore`).

## Project layout

```
app/src/main/java/com/samosa/player/
  MainActivity.kt                 bottom navigation + runtime permissions
  data/                           MediaStore models/queries, Prefs, HistoryStore, WebStore, TrashStore
  ui/                             media list, downloads, browser, adapters
  player/                         PlayerActivity, PlaybackService, equalizer, SubtitleStyle
  download/                       DownloadManager helper
  util/                           formatters, permissions, media sniffer, ThemeManager
  widget/                         home-screen widget providers
```

## Notes

- `gradle.properties` pins Gradle to `D:\jdk-17.0.12` (edit if your JDK lives elsewhere).
- `local.properties` points at the local Android SDK.
- Media access uses `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO` on Android 13+, falling
  back to `READ_EXTERNAL_STORAGE` on older releases.
- Status Saver reads WhatsApp's hidden `.Statuses` folders directly, which needs
  "All files access" (`MANAGE_EXTERNAL_STORAGE`) on Android 11+.
