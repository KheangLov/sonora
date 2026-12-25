# Sonora: a fast, free music player for Android, powered by YouTube

A native Kotlin + Jetpack Compose music app. It works like Spotify, takes its catalog from YouTube / YouTube Music the way ReVanced and NewPipe do, plays audio only, has no ads, needs no account, and plays offline.

## Features

**Listening**
- Search YouTube Music songs, with live suggestions and recent searches
- Home feed with Quick picks based on what you last played, plus Trending, Viral, Chill, Throwback and more. Pull to refresh.
- Mood chips (Chill, Focus, Workout, Party, Sleep…) and a colorful "Browse all" genre grid
- **Endless autoplay that learns your taste.** Tapping a song starts a radio, and the queue tops itself up as it runs low. The next songs come from YouTube Music's own radio (music only, personalised when signed in) and are re-ranked on your phone by what you like, play, finish, skip and dislike, by the language you usually listen in, the versions you go for (remix, acoustic, slowed…) and your usual song length. The same artist never plays back to back, and songs you just heard wait their turn. The logic lives in `data/recs/`.
- **Made for you.** Home has mixes Sonora builds from your listening: Your Mix, a mix for each favourite artist, Discover (artists you haven't played yet) and On Repeat. A mix only shows up if it has at least 8 songs, and YouTube Music mixes that turn out empty are removed from Home.
- Background playback with a lock-screen and notification player. Works with Bluetooth, headset buttons and Android Auto via Media3 MediaSession.
- Shuffle, repeat one/all, queue editing (jump to or remove a track), play next, add to queue
- Sleep timer (minutes, or "end of this song") that fades the music out instead of cutting it off, sharing
- Queue: jump to, remove or drag a song to a new spot, or clear everything after the current one
- Skip silence (Equalizer → Effects) trims long silent intros, outros and gaps
- **Lyrics.** Time-synced lyrics (from LRCLIB) that follow the song: the current line is highlighted and you can tap any line to jump there. Falls back to YouTube Music's lyrics, and results are cached for offline use.
- **Dislike.** Hide a song everywhere (search, home, radio, Liked, playlists). If it's playing, it's skipped. Library → Disliked songs lists everything you've hidden, and you can undo one or restore them all.
- **Content filter.** Thai / Thailand content is blocked everywhere: Thai-script titles, Thai keywords, Thai labels and artists. It applies to search queries, suggestions, results, the home feed, radio/autoplay and YouTube Music lists. The rules live in `data/filter/ContentFilter.kt`.
- **Poweramp-style equalizer.** 10-band graphic EQ (31 Hz–16 kHz, ±15 dB) with preamp, a live spectrum analyzer under the response curve, 16 built-in presets plus your own saved presets, bass & treble tone knobs and a peak limiter. An Effects tab adds balance, stereo expand, mono, tempo (pitch preserved) and a volume knob. It runs as Sonora's own DSP inside ExoPlayer, so it sounds the same on every phone and on speaker, wired or Bluetooth.

**Offline**
- **Download any song.** It is saved to private app storage and plays with no connection.
- "Download all" for Liked Songs and playlists
- **Saved automatically.** Songs you play are kept on the phone, so replays need no internet. A song you hear for 30 seconds is saved in full even if you skip it, and on Wi-Fi the next two songs in the queue are saved ahead.
- **Automatic downloads** for liked songs, your 50 most played songs and any playlist you mark "Keep offline". Wi-Fi only (default) and "only while charging" options. Automatic downloads you no longer need (a song you unliked) are removed; songs you downloaded yourself never are. A song already saved while playing becomes a download instantly, with no internet.
- **Smart storage.** Pick how much space songs saved while playing may use (512 MB to 8 GB, default 2 GB). When it's full, copies of downloaded songs go first, then half-saved songs, then the ones you haven't played longest; liked songs go last.
- **Offline mode.** Songs that play offline carry a mark; offline, the rest fade out. Home offers your saved songs, Library → Offline & storage → See all lists them, the player skips songs that aren't saved and keeps going with saved ones when the queue ends, and it picks up again when the internet is back.
- Artwork is cached (300 MB) so your library looks right offline too
- Liked Songs, playlists and history are stored locally in Room. They work offline and need no account.
- **Backup and restore.** Library → Back up library saves likes, dislikes, listening history and playlists to a file; Restore merges a file back in (nothing is deleted).

**Updates**
- **Update available** shows in the app when a newer build is out (Library → Sonora shows the version and checks on tap). It downloads the APK and opens Android's installer; it installs over the app you have and keeps your library. Needs the release key set up (see Signing).

**Quick actions**
- **Launcher shortcuts.** Long-press the Sonora icon: Continue, Shuffle liked, Search (opens with the keyboard up) and Downloads. Drag one to the home screen for a one-tap button.
- **Quick Settings tile.** Add "Sonora" to the notification shade: it shows the song, plays and pauses with a tap, and a long-press opens the player.
- **Repeat in the notification** and on the lock screen, next to ♥ (off → all → one).

**Themes (Library → Appearance)**
- **10 color themes:** Electric (lime, the default), Artwork (follows the cover of the song that's playing), Material You (your wallpaper colors, Android 12+), Sunset, Ocean, Nebula, Blossom, Aurora, Gold and Crimson. Picking one fades the whole app into it; there's a live preview at the top of the screen.
- **Background:** Midnight (dark, tinted with your color), Graphite (neutral) or AMOLED (pure black).
- **Player style:** Cover (big square artwork) or Vinyl (the cover as the label of a record that spins while it plays).
- **Motion:** Full, Reduced (quicker, no looping effects) or Off. Android's "Remove animations" setting always wins.
- The home-screen widget's play button takes the theme color too.

**UI and UX**
- Dark theme, bold type, glowing accents and motion everywhere (all of it optional, see Motion above)
- The full-screen player has a slowly drifting aurora of the artwork's colors that pulses with the music's beat and bass (measured on the phone, only while the player is open)
- The mini player's artwork flies up into the full player and back down when you close it
- Play / pause morphs between the two shapes; liking a song sets off a little burst
- Glass nav bar: frosted (real blur on Android 12+), and slidable: press and slide along it, the pill follows your finger, stretches a little, ticks past each tab and switches on release (taps still work); screens slide in and tabs fade through each other
- Home, Library and playlists rise into place as they load; cards squish a little when pressed; playlist headers drift and fade as you scroll
- The artwork grows slightly while playing and shrinks when paused. Swipe it left or right to skip.
- Drag the player down to dismiss it. Swipe the mini player sideways to skip, or up to open the player.
- Back always does the expected thing: closes the player or equalizer first, then clears a search or a mood, then goes back a screen
- The mini player has a live progress line
- Animated equalizer bars mark the song that's playing in every list
- Shimmer placeholders while loading, empty and offline states that tell you what to do, and edge-to-edge layout

## Performance

| What | How |
|---|---|
| Instant start | Only 1 s of buffer is needed before playback begins (`DefaultLoadControl`) |
| No YouTube throttling | Streams are fetched in 1 MB range chunks (`YtDataSource`). Downloads use 2 MB chunks. |
| Smooth scrolling | Artwork is decoded at the size it's shown (160 px rows, 1080 px player). Lists are keyed. Data classes are `@Immutable`. |
| Few recompositions | The seek bar, mini-player progress, equalizer and shimmer animate in the draw phase only |
| Smooth motion | Every effect (aurora, beat glow, spinning vinyl, nav pill, press squish, list entrances) changes only draw or layer properties on its own layer, so it never recomposes the UI. The player's glow updates about 30 times a second (it drifts slowly, so it looks the same as 120) with brushes built once, not per frame, and starts after the player's opening slide. Looping effects stop when paused, in the background, with Motion Reduced/Off, and on phones Android marks as low on memory. The music meter is one pass over each audio buffer and runs only while the player is open. Card press feedback is a modifier node with no per-card state. The nav bar's blur re-uses the screen's own display list (no extra drawing of the screen) and is off on Android 11 and older and on low-memory phones; the sliding pill moves in the draw phase only. The player's clock re-draws only its own label once a second. |
| Theme changes | Picking a theme fades for 0.45 s. The Artwork theme switches color instantly on each new song, since a fade would redraw every screen on every track change. |
| Compiled ahead of time | `src/main/baseline-prof.txt` plus `androidx.profileinstaller`: the app's code and Compose are compiled when the APK is installed, not after days of use |
| Fast lookups | Stream URLs are cached until they expire. Home feed sections load in parallel and are cached for 30 minutes. Artwork colors use an LRU cache. |
| Small APK | R8 minify + resource shrinking. No DI framework and no Google Play Services. |

## Build it

### Option A: GitHub, no setup needed
1. Create a new GitHub repo and push this folder to it.
2. The **Actions** tab runs `Build APK` automatically.
3. Download the `Sonora-release-apk` artifact and install it on your phone. You'll need to allow installs from unknown sources.

### Option B: Android Studio
1. Open this folder in Android Studio (Ladybug or newer).
2. Let Gradle sync. It needs JDK 17, which Android Studio bundles.
3. For a quick test run the `app` config. For full speed use `./gradlew assembleRelease`.

> Debug builds of Compose apps are slow by design. **Judge performance on the release APK.**

## Signing: install updates without uninstalling

Android only installs a new APK over the old app when both are signed with the same key. CI used
to sign each build with a fresh debug key, so every update needed an uninstall (and wiped your
library). Now CI signs every build with one release key.

**Easiest, works from a phone:** add one GitHub Actions secret, `SIGNING_PASSPHRASE`, set to a long
random password (20+ characters, from a password manager). Repo → Settings → Secrets and
variables → Actions → New repository secret (in a phone browser, switch to the desktop site if
Settings is hidden). CI builds the same key from it on every run
(`.github/scripts/derive_signing_key.py`), so there's no keystore file to keep: just keep the
passphrase. Anyone with the passphrase can sign builds as Sonora, so keep it private.

**Or bring your own keystore** in two secrets:

| Secret | Value |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | your keystore file, base64-encoded |
| `SIGNING_PASSWORD` | its password (store and key) |
| `SIGNING_KEY_ALIAS` | optional, defaults to `sonora` |

One-time setup on a computer with Java and the [GitHub CLI](https://cli.github.com):

```sh
keytool -genkeypair -v -keystore sonora-release.jks -alias sonora \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Sonora"
gh secret set SIGNING_KEYSTORE_BASE64 -R KheangLov/sonora < <(base64 < sonora-release.jks | tr -d '\n')
gh secret set SIGNING_PASSWORD -R KheangLov/sonora   # paste the same password when asked
```

Keep `sonora-release.jks` and its password somewhere safe (a password manager). Never commit it.
If the key is ever lost, the next build needs one more uninstall.

Without the secrets the build still works, signed with a throwaway debug key (the run's summary
says so). Locally, put `storeFile`, `storePassword` (and optionally `keyAlias`, `keyPassword`)
in a git-ignored `keystore.properties` to sign with the same key.

Every CI build also gets a higher `versionCode` (100 + the run number), and each signed build of
`main` is published as a GitHub Release, which the app's **Update available** check installs from.

## Architecture

```
app/src/main/java/com/sonora/music/
├── AppGraph.kt              # singletons (OkHttp, Room, cache, repos) — no DI lib
├── data/
│   ├── youtube/             # NewPipeExtractor bridge: search, suggestions, streams, related, home feed
│   ├── db/                  # Room: songs (likes/history/downloads), playlists, search history
│   ├── download/            # WorkManager chunked downloader
│   └── LibraryRepository.kt
├── playback/
│   ├── PlaybackService.kt   # Media3 MediaSessionService + ExoPlayer
│   ├── fx/                  # Equalizer + effects: settings/presets store, biquad DSP AudioProcessor
│   ├── YtDataSource.kt      # yt://song/<id> → downloaded file → disk cache → YouTube
│   └── PlayerConnection.kt  # MediaController wrapper exposing StateFlows to the UI
└── ui/                      # Compose: home, search, library, collection, player
```

## Maintenance: when YouTube breaks playback

YouTube changes its internals regularly. When songs stop playing, update this line in `app/build.gradle.kts` to the
[latest NewPipeExtractor release](https://github.com/TeamNewPipe/NewPipeExtractor/releases):

```kotlin
implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
```

Then rebuild. That fixes it most of the time.

A weekly GitHub Actions run (Mondays) rebuilds the app and runs a live YouTube smoke test
(`app/src/test/.../YouTubePlaybackSmokeTest.kt`): it searches YouTube Music, resolves an audio stream and
downloads its first bytes. GitHub emails you if it fails, which usually means it's time to bump NewPipeExtractor.
If YouTube bot-checks the CI server, the test is skipped rather than failed. Run it yourself with
`./gradlew :app:testDebugUnitTest -Psonora.smoke=true`.

NewPipeExtractor v0.27.2 and later are partly written in Kotlin 2.5, so moving past v0.27.1 also means
upgrading this project's Kotlin plugin (and the Android Gradle plugin and KSP to match) to 2.4 or newer.

## Notes
- This is a personal project. Streaming and downloading from YouTube without Premium is against YouTube's Terms of Service. Use it for yourself and don't publish it on the Play Store.
- NewPipeExtractor is GPL-3.0, so if you distribute this app its source must also be GPL-3.0.
- The release build is signed with the debug key for convenience. Use your own keystore if you share the APK.
