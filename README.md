# Verbatim

A professional voice recorder for Android, with a Wear OS companion. Crash-proof recording, private on-device transcription with timestamps and speaker labels, AI summaries, background playback and a searchable library. No ads, no account.

## Features

**Recording**
- Crash-proof: raw audio hits storage every second; interrupted sessions are rebuilt on next launch
- Presets: Memo, Meeting, Lecture, Interview, Music. Formats: M4A (AAC), Opus, FLAC, WAV
- Mic sources (Standard / Voice / Room / Raw), noise reduction, auto level, echo cancellation, +18 dB boost, skip silence
- USB, wired and Bluetooth mics; live waveform and dBFS meter
- Bookmarks from the app, notification, widget or watch
- **Live transcription** while recording (Android 13+): transcript ready the moment you stop
- **Auto-split** long sessions into parts (30 min / 1 h / 2 h) without a gap
- **Scheduled recordings** (one-off or repeating) with automatic stop
- **Home-screen widget**: record, live timer, pause, bookmark; Quick Settings tile and launcher shortcut

**Playback & editing**
- Background playback with **lock-screen, notification and Bluetooth controls**; mini player
- 0.5–2× speed, −10/+30 s, tap-to-seek waveform, **voice boost**, **skip silence**, **A–B loop**
- **Trim** or **cut out the middle**; bookmarks and transcript timestamps move with the edit

**Transcripts & AI** (all on the phone)
- **Timestamped transcript**: tap a line to jump there; the current line highlights as it plays
- **Speaker labels** (estimated from voice pitch/tone), rename speakers
- **Summary** via Gemini Nano on supported phones, offline engine elsewhere; **action items**, keywords
- **Smart titles** from what was said (never overwrites a name you chose)
- **Export** to PDF, Word (.docx), text, Markdown or SRT subtitles

**Library**
- Search titles, notes, tags, summaries and full transcripts (with matching snippets)
- Folders, **tags**, **colour labels**, star; **multi-select** to move, tag, share or delete
- **Import** audio files from other apps (MP3, M4A, WAV, FLAC, Ogg…) to transcribe them
- 30-day trash; automatic copy to `Recordings/Verbatim`; optional **Google Drive backup**
- **Tablet layout**: library and player side by side

**Universal**
- Android 8 and newer; newer-only features switch off cleanly on older phones
- Adapts to every screen: phones, landscape, foldables, tablets (navigation rail, three-pane library/player/transcript), Chromebooks
- Keyboard shortcuts (Space, R, P, B, arrows, Esc, Ctrl+1/2/3) and right-click menus
- **Android Auto**: browse Recent / Starred / Folders and play recordings; Bookmark and Record-memo buttons on the car screen
- Transcription in any language your phone supports; **on-device transcript translation**
- Accessibility: screen-reader headings and live updates, large-text-safe timer, high-contrast theme

**More tools**
- **Clean up audio**: noise reduction, echo reduction, volume levelling (with Undo)
- **Clips**: share a section as audio or as a vertical **captioned video**
- **Meeting mode**: titles from your calendar; attendees suggested as speaker names
- **Live quality check** while recording (too quiet, clipping, muffled mic)
- **Smart folders** (This week, Meetings, Action items, Not transcribed, Over 30 min) and a **calendar view**
- **Backup to any folder** (SD card, USB drive, sync apps)

**Wear OS**
- Record on the watch; the file is sent to the phone and appears in the library
- Bookmark, pause or stop a recording running on the phone, with its live timer on the watch
- Watch **tile** and **watch-face complication** to start recording in one tap

## Testing

Every push runs unit tests plus UI tests on phone, tablet and foldable emulators. Screenshots from each device are published to the [`screenshots` branch](https://github.com/yzquierdo17-web/Verbatim/tree/screenshots).

## Install

Every push builds signed APKs in GitHub Actions (artifact **Verbatim-apk**): `app-release.apk` for the phone (Android 10+) and `wear-release.apk` for the watch (Wear OS 3+, install with `adb install` or Wear Installer). Same key every time, so updates install over the old version.

## Google Drive backup: one-time setup

Google requires every app that uses Drive to be registered. It's free and takes about 5 minutes:

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create a project (e.g. "Verbatim").
2. **APIs & Services → Library**: enable **Google Drive API**.
3. **APIs & Services → OAuth consent screen**: External, app name "Verbatim", add your Gmail as a **test user**.
4. **Credentials → Create credentials → OAuth client ID → Android**:
   - Package name: `com.verbatim.recorder`
   - SHA-1: `81:2E:DF:1C:40:FD:5F:A1:E2:7A:97:B7:C7:F7:7C:87:05:59:A0:18`
5. In Verbatim: Settings → Cloud backup → turn on Google Drive and approve.

The app only gets the `drive.file` scope: it can see the files it uploads and nothing else.

## Notes and limits

- **MP3 export** isn't offered: Android ships no MP3 encoder. M4A plays everywhere MP3 does; MP3s can still be imported.
- **Transcription** uses the phone's on-device speech model (Android 13+). On Pixels, download your language under Settings › System › Languages › Speech if asked.
- **Speaker labels** are an estimate from voice characteristics, best with clearly different voices.
- **Gemini Nano** summaries need a supported phone (recent Pixels/flagships, AICore) and English; others get the offline summary.
- **Scheduled recordings** need "Alarms & reminders" and, on Android 14+, "Full-screen notifications" permission (Settings shows a button for each). Android requires the app to come on screen to start the mic.

## Audio formats

Verbatim imports far more than Android plays by itself. Files the phone can't play are converted once on import (lossless sources to FLAC, others to M4A); the audio of video files is extracted the same way. You can also share files to Verbatim, or use "Open with Verbatim" in a file manager.

- **Verbatim's own decoders** (Kotlin, `audio/decode/`): WAV and RF64 in every common variant (8–32-bit, float, A-law, μ-law, IMA and Microsoft ADPCM), AIFF and AIFF-C (including Apple IMA4), Core Audio (CAF) and Apple Lossless (ALAC) in M4A or CAF. Tested sample-for-sample against FFmpeg.
- **FFmpeg** (`scripts/build-ffmpeg.sh`, audio decoders only): WMA (all versions), AC-3, E-AC-3, DTS, TrueHD, MLP, APE, WavPack, TTA, TAK, Musepack, DSD (DSF/DFF), RealAudio, AMR, GSM, MP2, ATRAC, aptX, SBC and many more, from MKV, MP4, AVI, FLV, Ogg, ASF and other containers.

FFmpeg is licensed under the LGPL 2.1; this build enables no GPL or non-free components. Its source is fetched by the build script from the official FFmpeg repository (tag `n7.1`), and the app's own source and build script are in this repository so the libraries can be rebuilt and relinked.
