# // MUSIC_MODE for Android

**A cyberpunk music screen for your phone.** Open Music Mode and your phone becomes a neon music hub. It brings Spotify, YouTube, YouTube Music and the music files on your phone together in one place, with a floating button so it's one tap away from any app.

`SYS.AUDIO ▮ ONLINE` · `SRC: SPOTIFY + YOUTUBE + LOCAL` · no account needed · no ads

<img src="docs/screenshot.png" alt="Music Mode for Android: big neon clock, now-playing card, player controls, and the Spotify, YouTube and YT Music buttons" width="360">

**[⬇ Download the latest Music Mode for Android (APK)](../../releases/latest)**

> **Status: 1.4.1.** Tested on a Samsung Galaxy S20+ (Android 13). Needs Android 8.0 or newer. If something doesn't work on your phone, please [open an issue](../../issues).

---

## Features

- **Now playing.** A big glitchy clock, the current song, artist and cover art, a progress bar, play/pause/skip, and a volume slider. Once you turn on *notification access*, it shows and controls whatever is playing on your phone: Spotify, YouTube, YouTube Music, or Music Mode itself.
- **Your own music (LOCAL tab).** Plays the songs saved on your phone right inside Music Mode, with cover art, **Play all** and **Shuffle**. Music keeps playing in the background and has controls in your notifications and on the lock screen.
- **YouTube and YouTube Music, ad-free, with the screen off.** Videos play in a built-in player with ads blocked, and keep playing when you lock your phone or switch apps, with play/pause/next on the lock screen. Songs you play there show up in the YOUTUBE tab so they're one tap away.
- **Spotify, without leaving Music Mode.** Link your account to browse **your playlists and Liked Songs**, and search Spotify right in Music Mode: tap a song and it plays on your phone through Spotify in the background, with no switch to the Spotify app (Spotify starts itself if it was closed). Each playlist has **PLAY ALL** (in order) and **SHUFFLE** (random song, shuffle on). Needs Spotify Premium.
- **OFFLINE button.** Shows your saved Spotify library (it's kept on the phone) and plays your **downloaded songs**. Search looks through your saved songs. If the phone has any internet, only the tiny play command is sent, so songs still start in the background. With no internet at all, Spotify only lets other apps switch between songs it already has queued (needs *notification access*, NOW_PLAYING): start a playlist in Spotify once, and its songs switch from Music Mode after that.
- **TIKTOK.** Watch your For You feed inside Music Mode, with no app switching. It uses TikTok's computer site (its phone site stops the feed after a couple of videos), so swipe up or down to move through it. It keeps playing with the screen off, and the lock-screen buttons pause it or skip to the next video. TikTok only lets logged-in users search, so the TIKTOK search option asks you to log in once with phone, email or username; Music Mode remembers it.
- **Search bar.** Type a song, artist or video and pick SPOTIFY, YOUTUBE or YT MUSIC.
- **Floating music button.** Turn on **FLOAT BTN** and a small neon button stays on top of your other apps and games. Tap it to jump back to Music Mode, drag it anywhere.

## Install

1. On your phone, download **`Music-Mode-Android-1.4.1.apk`** from the [Releases](../../releases/latest) page.
2. Open it. Android will ask you to allow installing apps from your browser or Files app: allow it, then tap **Install**.
3. Open **Music Mode** from your app list.

Because the app isn't from the Play Store, Play Protect may show a warning the first time. Tap **More details → Install anyway**.

## First run

Music Mode asks for each permission only when you use the feature that needs it:

| Permission | Asked when | Why |
|---|---|---|
| Music and audio | You open the LOCAL tab | To list and play the songs on your phone |
| Notifications | You open the LOCAL tab | To show the player controls in your notifications |
| Notification access | You tap **ENABLE NOW_PLAYING** | To see and control what Spotify or YouTube is playing |
| Display over other apps | You turn on **FLOAT BTN** | For the floating music button |

Music Mode doesn't collect anything. It has no account, no analytics and no ads. Your Spotify login (if you link it) stays on your phone.

## Linking Spotify (optional)

To see your playlists and Liked Songs, open the SPOTIFY tab, tap **DASHBOARD**, create an app on the Spotify Developer Dashboard (tick **Web API** and **Android**), add the Redirect URI `musicmode://callback`, then paste its Client ID into Music Mode and press **CONNECT**.

## Building it yourself

See [BUILDING.md](BUILDING.md).
