# Verbatim

A professional voice recorder for Android: crash-proof recording, on-device transcription, bookmarks, trimming and a searchable library. No ads, no account, nothing leaves the phone.

## Why it's better than Easy Voice Recorder

| | Easy Voice Recorder (free / Pro $4.99) | Verbatim |
|---|---|---|
| Ads | Free version has ads | None |
| Crash / kill safety | Recording can be lost | Raw audio written to disk every second; interrupted sessions rebuilt on next launch |
| "My recordings vanished" | Common complaint | 30-day trash + automatic backup copy to `Recordings/Verbatim` (survives uninstall) |
| Transcription | — | On-device, private (Android 13+), searchable |
| Bookmarks while recording | — | From the app or the notification; jump to them in playback |
| Search | Filenames | Titles, notes, folders and full transcripts |
| Trim | Pro | Included |
| Folders | Pro | Included |
| Bluetooth / USB mics | Pro (BT) | Included, picker on the record screen |
| Formats | WAV/AAC/AMR (MP3/FLAC Pro) | M4A (AAC), Opus (tiny speech files), WAV |
| Presets | — | Memo, Meeting, Lecture, Interview, Music |
| Notes per recording | — | Yes |
| Quick start | Widget | Quick Settings tile + launcher shortcut |

## Features

- **Recording engine**: AudioRecord → raw PCM on disk → hardware encode on stop. 16/44.1/48 kHz, mono/stereo, 16–320 kbps.
- **Mic sources**: Standard, Voice, Room (wide), Raw/unprocessed. Noise reduction, auto level, echo cancellation, +18 dB boost, skip-silence.
- **Live view**: scrolling waveform, dBFS meter with clip warning, bookmark counter.
- **Background**: foreground service with Pause / Bookmark / Stop & save in the notification, wake lock for multi-hour sessions.
- **Library**: grouped by day, star, folders, search with transcript snippets, trash with restore.
- **Player**: tap/drag waveform to seek, 0.5–2× speed, −10 / +30 s, bookmarks list, notes, share (file named by title), save copy to phone.
- **Transcription**: streams the recording into Android's on-device speech recogniser as a segmented session (works for long recordings). On Pixels, download your language under Settings › System › Languages › Speech if prompted.

## Build

Every push builds a signed release APK in GitHub Actions (artifact **Verbatim-apk**). Same signing key every time, so new builds install as updates.

Requires Android 10+.

## Roadmap ideas

- Home-screen widget and Wear OS tile
- Cloud auto-upload (Drive / Dropbox)
- Speaker labels and timestamps in transcripts
- Import audio files
- MP3 / FLAC export
