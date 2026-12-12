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

**Wear OS**
- Record on the watch; the file is sent to the phone and appears in the library
- Bookmark or stop a recording running on the phone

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
