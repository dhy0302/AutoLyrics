<p align="center">
  <img src="assets/logo-192.png" alt="AutoLyrics logo" width="96">
</p>

<h1 align="center">AutoLyrics</h1>

<p align="center">
  Reads system playback state, matches lyrics across sources, and renders
  <b>word-by-word</b> highlighting in a floating window or inside the app<br>
  Not tied to any player &mdash; anything that speaks MediaSession works
</p>

<p align="center">
  <a href="README.md">English</a> &middot; <a href="README_ZH.md">简体中文</a>
</p>

---

> **In one sentence**: whatever app you listen in, AutoLyrics finds the lyrics
> and sticks them on your screen, highlighted word by word. No track switching,
> no copy-pasting, no changing players.

---

## ⬇️ Download

Grab the latest APK from the **[Releases page](https://github.com/dhy0302/AutoLyrics/releases)**.

| Item | Value |
| --- | --- |
| Requirements | Android 8.0 (API 26)+ |
| Architecture | Universal single APK, no native libs, installs everywhere |
| Size | ~2.3 MB release / ~18.5 MB debug |

On first install you will need to allow "install from unknown sources".
The repo builds automatically with GitHub Actions: push code, get a signed
release &mdash; no local packaging required.

### Versions and history

Every release has its own tag, formatted as `v1.19.197-build275` (version name +
Android `versionCode`). **All historical versions are kept** &mdash; scroll down
the Releases page to download any older build, which is handy when you need to
roll back to diagnose a problem.

APK filename format: `AutoLyrics-1.19.197-build275-{shortSHA}-release.apk`
(version name - build number - short commit SHA - signing type)

> Every historical build is preserved; scroll down to find any of them.
> The `Latest` tag always points to the most recent publish.

>⚠️ **Always bump `versionCode` when building yourself** (in
> `app/build.gradle.kts`). Each release depends on it to generate a new tag;
> reusing a number collides with an existing Release and the new APK gets
> appended to the old release page instead of creating a new one.

### Three manual steps before every publish

Pushing code automatically triggers a build and a Release, but **three things
must be done by hand beforehand**. Skipping them leaves users without release
notes, or reading stale documentation:

| # | What to do | What breaks if you skip it |
| --- | --- | --- |
| 1 | Add a `## v{version} · build{code}` section at the **top** of [`CHANGELOG.md`](CHANGELOG.md) | The Release page shows "no changes recorded in CHANGELOG.md for this release" |
| 2 | Update this README (and `README_ZH.md`) wherever behaviour changed | Docs contradict the app (removed features, changed rules, outdated sample version) |
| 3 | Update the current version row and artifact table in [`BUILD.md`](BUILD.md) | Build instructions stay months behind, and no longer point at the current artifacts |

The heading must be exactly `## v{version} · build{code}`, for example
`## v1.12.6 · build40`. The workflow slices everything up to the next `## `
heading and renders it at the top of the Release page.

**Write release notes for users**: say what changes for them, not which files
were edited. The Release page is laid out as
"title → what's new → version info → which package to grab → install notes",
and the notes sit at the very top, so the first sentence should be the most
useful thing you can say.

**Places in the README that go stale most often**:

- the sample version number under "Versions and history"
- the sizes in the first table (both release and debug)
- how many channels and which switches are described under "Display"
- the caching rules under "Cache" (when a negative cache entry is written)
- the capability descriptions in each table under "Features"

**For BUILD.md, check**: the current version row in the "Artifacts" table, the
package name / version line, and the newest version record at the bottom.

---

## Quick start (three permissions)

| # | Permission | Where | Why it is needed |
| --- | --- | --- | --- |
| 1 | **Notification access** | Settings → Notifications → Notification access → tick AutoLyrics | **Required.** Without it `getActiveSessions()` throws `SecurityException` and no playback info can be read at all |
| 2 | **Display over other apps** | Settings → Apps → Display over other apps | Desktop lyrics |
| 3 | **Notifications** | First-launch prompt (Android 13+) | Playback info in the shade |

The home screen checks each one and links straight to the right system page.
Permissions take effect immediately when you come back.

> Consider disabling battery optimisation for this app, otherwise the
> background service tends to get killed.

---

## Features

### Reading playback state

| Capability | Details |
| --- | --- |
| Session scanning | `MediaSessionManager` reads every active session: title / artist / album / duration / live position / artwork / playback state |
| Session selection | With several sessions alive it picks **stickily** and never flip-flops (same priority: previously selected and still playing → first one playing → previously selected → first one) |
| Notification fallback | For apps that do not expose MediaSession, title and artist are parsed from the media notification (position estimated from the wall clock) |
| Blocklist | Ignore playback from specific package names |
| Transport control | Standard `TransportControls`: seek / previous / play-pause / next, with availability marked by `PlaybackState.actions` |

### Fetching lyrics (multi-source aggregation)

Five sources ship with the app. Four distinct things are easy to confuse, so
they are spelled out separately:

| Concept | What it actually is |
| --- | --- |
| **Default order** | `QQ → NetEase → Kugou → Kuwo → Lrclib` (`SettingsStore.DEFAULT_ORDER`) |
| **User-adjustable order** | Reorderable in settings; each source can also be disabled independently |
| **Enabled sources** | Defaults to all five; disabled sources are skipped entirely |
| **Fallback chain** | **Not a fixed priority.** See below — the highest score across *all* sources wins |

Earlier sources hit more often (QQ and NetEase have the best word-level
coverage); Lrclib is the overseas fallback. All five are built in &mdash;
nothing to download, no subscription.

**How the fallback actually resolves.** It is not "try source 1, then source 2".
Every enabled source is queried for candidates once, then the results go through
an eight-step descending score ladder. In each round every source is re-scanned
from the top of the order, and the first hit wins:

```
round 1: accept only score >= 1.00   (scan all enabled sources, in order)
round 2: accept only score >= 0.97
...
round 8: accept only score >= 0.70   (the effective floor)
```

So the rule is **highest score first, order breaks ties** — not absolute source
priority. A 0.99 result from NetEase beats a 0.60 result from the source listed
above it. Order only decides between candidates of equal score.

Per-source pipeline:

```
search → score and pick the best candidate → fetch → pick a parser by format → validate
```

A source that returns nothing usable simply contributes no candidate; it does
not stop the others.

| Source | Format | Word-level | Notes |
| --- | --- | --- | --- |
| **QQ Music** | QRC / LRC | ✅ word-level | Decrypts 3DES + QRC for word-level lyrics; falls back to plaintext LRC when decryption does not succeed. **First in the default order** because its word-level coverage is the best |
| **NetEase Cloud Music** | LRC / QRC / YRC-JSON | ✅ word-level | Since v1.18.20 the QRC body lines inside `yrc` are recognised (they used to be mistaken for metadata and dropped entirely) |
| **Kugou Music** | KRC | ✅ true word-level | Every character carries start/end times, so word-level colouring is the best you can get; anonymous fetching is stable |
| **Kuwo Music** | KRC / LRC | ✅ word-level | Uses the encrypted channel for word-level lyrics; falls back to the plaintext mobile endpoint (whole lines) when that channel is unavailable |
| **Lrclib** | LRC | ❌ | Community open-source library, overseas fallback |

> QQ was removed in v1.6.0 because of anonymous rate limiting. It was later
> reinstated with the QRC channel and now sits **first** in the default order.
> That is safe because ordering is a tie-break, not a gate: if QQ returns
> nothing, the other four still contribute candidates in the same round.
> Failures are reported as failures — never written into the 3-day negative
> cache as "this song has no lyrics".

Every lyric source is a built-in Kotlin implementation shipped with the app.
There is no plugin system, no subscription link, and no downloading lyric
source code over the network &mdash; source updates ship with app releases.

### Word-level vs whole-line

When word-level lyrics are available you get karaoke-style per-character
colouring; when they are not, it degrades to whole-line highlighting.

Supported lyric formats:

| Format | From | Structure |
| --- | --- | --- |
| **LRC** | Common | `[mm:ss.xx]text`, supports multiple timestamps per line, `[offset:]`, and translation merging (aligned when within ±300ms) |
| **KRC** | Kugou | `[lineStart,lineLength]<relativeStart,duration,0>char`, with inline `<1>original<2>translation<3>phonetic` tags |
| **YRC** | NetEase | `{"t":lineStart,"c":[{"t":charStart,"c":"char"}]}` |
| **QRC** | QQ (legacy) | `[lineStart,lineLength]<start,duration,0>char` |

### Matching algorithm

The core of cross-source matching. It would rather miss than pick the wrong
song.

```
score = 0.55 × title similarity + 0.25 × artist similarity + 0.20 × duration agreement
```

An **eight-round ladder** decides acceptance, from strict to lenient:
`1.00 → 0.97 → 0.95 → 0.90 → 0.85 → 0.80 → 0.75 → 0.70`.
Each round rescans every enabled source from the top and returns on the first
hit, so the effective rule is *global best score first, earlier source on
ties*. Candidates below `0.70` never enter the pool.

When either side's duration is unknown, the duration term is **excluded** and
the remaining weights are renormalised (0.55/0.80, 0.25/0.80) — an unknown
runtime is not evidence against a match. A *known but mismatched* runtime is
still penalised.

- **Normalisation**: lowercase → fold traditional to simplified → strip
  parentheticals → strip feat. → strip version suffixes (remaster/live/MV/
  explicit/deluxe…) → full-width to half-width → strip punctuation
- **Similarity**: the larger of "edit-distance similarity" and "token overlap"
  (the former resists reordering, the latter resists long titles diluting the
  score); containment alone scores 0.85~1.0
- **Duration check**: within 2s scores full marks, ≤5s scores 0.85, ≤10s
  scores 0.55, larger gaps decay with distance &mdash; same title with a
  different runtime is a strong exclusion signal
- **Bilingual search**: when the title contains traditional characters a
  simplified copy is generated too; both variants are searched and the
  candidates merged (Spotify broadcasts are often traditional, while
  Chinese-domestic sources only have simplified)

### Cache

| Layer | Lifetime | Notes |
| --- | --- | --- |
| Memory cache | 64-slot LRU | Entries carry a creation time and are re-checked against the configured lifetime on every read. Process-local only. |
| Disk — timeline lyric | **Unlimited by default** | Raw text plus translation; parsed on read. Configurable under Settings → Advanced. |
| Disk — "no lyrics found" | 3 days by default | Negative cache, timestamps only, so a genuinely lyric-less song does not hammer the network on every play. |

The two disk lifetimes are **independent**: a one-day lyric lifetime does not expire
a three-day "not found" record, and vice versa. Setting a lifetime to 0 means
unlimited.

**Eviction** follows the file's *last access* time, so a song you replay often stays
cached even if it was written long ago. Creation time (used for expiry) and access
time (used for eviction) are stored separately — reads refresh one and never touch
the other.

**Capacity** has two independent limits (file count and total bytes). Either one being
exceeded triggers eviction until both are satisfied. Eviction runs once at startup and
then every eighth cache write, so lowering a limit takes effect without restarting the
app. Lowering it in Settings → Advanced also triggers an immediate pass.

The figures shown in Settings → Advanced describe the **lyrics cache only** —
`cacheDir/lyrics`. Cover images and other caches live elsewhere and are excluded, so the
displayed usage and the two capacity limits always refer to the same set of files.

**Only "we looked and there is nothing" writes a negative cache**: a result
that failed because of a network or API error is not cached. Otherwise a
single disconnection while the screen is off would lock the song for three
days (symptom: "no lyrics found" long after the screen comes back, only
recoverable by tapping "refetch" manually).

That is why each source wraps its **search** and **fetch** stages separately in
`SearchOutcome` / `FetchOutcome`, and must **report success or failure
honestly**: `failed = true` means the request never got through (network, risk
control, malformed payload), which is strictly different from "we searched and
there really is nothing". Sources must not swallow exceptions into empty
values or empty lists &mdash; that would make the layer above mistake an
outage for "no lyrics".

When nothing is found, it also **retries with backoff** (3/10/30/60/120
seconds, about 4 minutes in total), so lyrics appear on their own once the
network is back &mdash; whether or not you open the app.

The disk cache stores **raw text only**, not parsed results &mdash; improvements
to the parsers automatically apply to old cache entries. Cache files carry a
format version, so a format change invalidates them exactly once.

### Display

| Mode | Details |
| --- | --- |
| Desktop floating window | The bottom toolbar switches directly between: font size / word-level / font colour (colour wheel) / transparent / lock. **Once locked only the lyrics remain.** Draggable, single or double line, vertical position can be remembered. Auto-hides when paused, temporarily hides while the in-app lyrics page is visible |

### Music Haptics (experimental, off by default)

Settings → Lab → **Music Haptics** turns the phone's vibration motor into a
beat/transient feedback channel: the app analyses the audio the player is
currently emitting and drives short vibrations in time with it.

**Permission**: it needs the **Microphone** (`RECORD_AUDIO`) permission, because
Android exposes playback audio to third-party apps only through
`AudioPlaybackCaptureConfiguration`, which is gated on that permission. The
system also shows its own confirmation dialog the first time capture starts.

**Privacy — what actually happens to the audio**

- Audio is captured **only while the feature is switched on and a media session
  is actively playing**. Turning the feature off stops capture immediately.
- The PCM is analysed **entirely on the device, in memory**: it is fed through
  an FFT to derive band-energy and transient features, then discarded on the
  same buffer. Nothing is written to storage, nothing is uploaded, nothing is
  handed to any third party.
- Only the derived **feature frames** (a few dozen floats per frame: band
  energies, a transient flag) are kept in memory long enough to drive the
  vibrator. They are not persisted after the session ends.
- There is no audio file, no waveform dump, and no network call in this path.
  The only network traffic the app ever makes is lyrics lookups.

**If you do not want this**, simply leave it off — the permission is never
requested and no capture object is created.

### Colour wheel

Three places have an HSV colour wheel: Settings → Lyrics page → lyric colour,
Settings → Floating window → font colour, and the "colour" button on the
desktop floating-window toolbar. The preview shows a decimal readout like
`RGB 130, 83, 195` (not hex &mdash; that string of digits is neither readable
nor adjustable for most people).

The in-app lyric colour is picked **automatically from the background** by
default: a semi-transparent white is laid over the artwork with its opacity
tuned until the text stays readable — which means the colour picks up the
hue of the cover, so **it differs from song to song**. This matches
SaltPlayer, whose lyric colour is semi-transparent for exactly that reason.
You can still pin it to a fixed colour in settings.

The lyrics-page theme follows the global day/night switch by default (the sun
and moon in the top-right corner of Settings): light flow in daytime, dark
flow at night. You can also force dark or light in the lyrics-page settings.
The floating window's font colour is a separate single colour and is not
affected by any of this.

The first two places have R/G/B input fields, so you can type exact values.
**The one on the desktop floating window is read-only**: the window is
`FLAG_NOT_FOCUSABLE` and cannot receive keyboard input, so input fields there
could never summon the keyboard. All three read and write the same setting and
stay in sync live.

**"Cancel" undoes this round of changes**: if you have not touched anything,
nothing happens; if you have (dragged the wheel or typed RGB values), it goes
back to how it looked when the panel opened; after restoring, pressing cancel
again does nothing &mdash; it does not keep stepping back. On the desktop
floating window, "cancel" also doubles as "close the panel".

Colours are **written to disk immediately**, bypassing the usual 300ms
debounce for settings &mdash; that debounce exists for continuous changes like
dragging a calibration slider, and using it here would leave a window where
"changed the colour and got killed immediately" loses the change.

| Notification shade | **Shows only the current song info** (it stopped showing lyrics in v1.18.7); tapping the notification opens the lyrics page; expanded, it has two buttons (overlay on/off, lock/unlock) |
| In-app lyrics page | Full-screen lyrics + flowing-light artwork background (pure CPU per-pixel compositing: small buffer with three offset rotating layers → mesh warp → heavy blur → scaled up to fill, matching SaltPlayer's pipeline) + dark/light flow themes + minimal mode + day/night theme |
| Top of lyrics page | Artwork + title / artist / lyric source, with "refetch" and minimal-mode toggle in the top right |

The **highlighted line sits at 7/16 of the way down the screen** (about 43.8%),
not vertically centred: the area above has to hold the song info and the
previous line while below there is only the next one, so the visual weight is
naturally high and centring makes the highlighted line look pushed into the
lower half. The position is controlled by `ANCHOR_FRACTION` in `HomeScreen.kt`
and is shared by normal and minimal mode.

**Desktop lyrics** can be toggled under Settings → Display, or straight from
the notification shade. **The in-app lyrics page is the main screen and is
always on.**

> Since v1.18.7 the notification no longer shows lyrics, so Settings only has
> one switch left: "desktop lyrics". But the notification itself stays &mdash;
> it is the keep-alive carrier for the background service, and removing it
> would stop desktop lyrics too. The translation and word-level switches are
> independent.

### Running in the background (foreground service)

Since v1.18.2 the app has a **background service** (`LyricsForegroundService`)
that keeps desktop lyrics rolling while you use other apps.

**Why it is needed**: since Android 8, the process may be frozen at any moment
once the app goes to the background. Without a foreground service, every
background coroutine (position polling, lyric line calculation, notification
refresh) stops along with it &mdash; the symptom is desktop lyrics **frozen on
the line that was playing when you left the app**, not even changing when the
track changes.

**Does it add a notification?** No extra notification appears. The background
service and the lyrics notification **share the same ID**, so all you ever see
is the one lyrics notification.

### Self-healing in the background (no manual intervention)

Getting lyrics from the network to the screen is a three-stage pipeline:
playback position → lyric line index → lyric rendering. Position is obtained
by querying the music app 10~20 times per second across process boundaries,
and that query throws when the player process is recycled.

Since v1.18.4 a single failure is no longer fatal, and the background service
checks its own heartbeat and restarts stopped loops by itself; since v1.18.5 it
checks stages ② and ③ as well, not just ①.

⇒ **All of this happens automatically; you do not have to do anything.**
The "health panel" and "probe logs" that existed for debugging in v1.18.10 have
been removed from release builds.

### The notification now only shows song info

**Since v1.18.7 the notification no longer shows lyrics**, only:

- Title: `Song name - Artist`
- Subtitle: album name, if there is one
- When nothing is playing: `AutoLyrics is running`

**But the notification never disappears**, and that is deliberate rather than an
oversight:

1. It is the **foreground identity** of the background service
   `LyricsForegroundService`. Remove it and the system reclaims the process
   &mdash; and **desktop lyrics stop along with it**.
2. It is the on/off entry point for desktop lyrics.

> If you **dismiss that notification manually** in system settings, you have
> effectively stopped the background service, and lyrics will stop updating
> while you are in the background. Opening the app again restores it.

### Two buttons on the notification

Expanded, there are two buttons, and each **label says what will happen when
you tap it**:

| Button | Current state → label |
| --- | --- |
| Desktop lyrics toggle | On → "turn off desktop lyrics" / off → "turn on desktop lyrics" |
| Overlay lock | Locked → "unlock desktop lyrics" / unlocked → "lock desktop lyrics" |

When you turn desktop lyrics on **from the notification**, the lock and
transparent-background flags are reset to "unlocked + opaque" &mdash; every
enabling starts from a clean, draggable state instead of inheriting whatever
was set last time.

### "Transparent" and "Lock" now live in the floating window

In v1.18.7 these two switches moved from the notification into the desktop
lyrics window; in v1.18.8 they moved again, from the title bar to the **bottom
toolbar** &mdash; because the title bar is not rendered at all in transparent
mode, and anything placed there could never be reached again.

**Unlocked**, the floating window looks like this:

```
┌─────────────────────────────────┐
│ ≡ Song title               ✕│  ← title bar (opaque mode only)
│                                 │
│This is the current lyric line  │
│                                 │
│ A-  18sp  A+  word  colour  transp.  lock │  ← toolbar (both backgrounds)
└─────────────────────────────────┘
```

Every button label in the toolbar follows the lyric colour you picked; the
"word-level" on/off state is shown with **font weight** (bold / regular) rather
than a different colour, so no lyric colour can ever make it unreadable.

| Switch | Where | Effect |
| --- | --- | --- |
| Transparent | Toolbar | Toggle rendering the background frame |
| Lock | Toolbar | Locked: not draggable, clicks pass through |

These are **the same switches as in Settings** (shared data), so the two views
never disagree.

**When locked, only the lyrics are on screen**: title bar, toolbar and source
label are all hidden. Unlock it under **Settings → Display → Lock position**.

> Locking uses `FLAG_NOT_TOUCHABLE`. Android does not support "this part of
> the window is clickable, the rest passes through", so a locked window is
> untouchable as a whole. That is a system limitation.

### Tapping the notification opens the lyrics page

Tapping the notification **opens the app straight to the lyrics page**:

- if you are on a secondary page such as "Settings → Lyrics page", it backs
  out to the lyrics page first;
- on entry it **forces a refetch** (bypassing the cache), so you never stare
  at an empty page.

Paused behaves the same way: the notification stays and shows the title and
artist.

> During v1.18.2 this switch meant "hide the entire notification", leaving a
> single line saying "notification lyrics are off" with no song name and no
> buttons. v1.18.3 fixed that.

> When you change the text of these buttons, **the notification's dedup key
> must include the corresponding state** (`overlayEnabled` /
> `overlayTransparentBg` / `overlayLocked`). Otherwise changing a switch in
> Settings does not re-post the notification and the button label stays stale,
> disagreeing with the actual state.

### Playback control and interaction

- Drag the progress bar to seek; transport control uses standard
  `TransportControls`
- Lyrics scroll freely; tap any line to jump to that time
- Three refresh precision levels:

| Level | Interval | Characteristics |
| --- | --- | --- |
| Smooth & power-saving | 200ms | Good enough and the most power-efficient, for whole-line lyrics |
| Standard | 100ms | Interpolated, accurate for word-level (default) |
| Extreme precision | 50ms | Interpolation plus low-pass smoothing, the closest word-level tracking, higher battery use |

All three levels use **time interpolation** (deriving the real position from
the `PlaybackState` report timestamp); only "Extreme" adds smoothing.

### Miscellaneous

- Global lyric offset (positive = lyrics appear later), for correcting time
  axis drift in individual sources
- Pin a lyric source: if a song was matched wrongly, search on the "lyric
  source" page and pick "use this source", and that source/candidate is used
  directly next time
- Debug page: lists candidates and scores per source, the fetch fallback
  trail, and the raw lyric text
- Open-source licence page (OssLicenses)
- "Check for updates" in the About page: queries the newest GitHub Release and
  compares it with the installed build, showing one of four outcomes:
  "up to date" / "new version available" / "your build is ahead" / "check
  failed". Newer/older is judged by **build number (`versionCode`)** &mdash;
  that is what Android uses to decide whether an upgrade can be installed
  over the top, and it increases monotonically; version names can go backwards
  when an old branch is re-published. The repository URL lives in
  `res/values/strings.xml` as `repo_url` rather than being hard-coded.

---

## Architecture

```
app/src/main/java/org/eu/dinghongyu/autolyrics/
├── App.kt                          Init: settings → cache → engine → polling
├── data/Model.kt                   TrackInfo / Lyric / LyricLine / LyricWord / PrecisionMode
├── media/
│   ├── MediaNotificationListener   Notification listener (permission carrier + fallback parsing + UI launch)
│   ├── LyricsForegroundService     Foreground service (v1.18.2): background keep-alive, shares the notification ID
│   ├── MediaSessionWatcher         MediaSession capture, session selection, transport control
│   └── PlaybackMonitor             The single source of truth: track / position / artwork / capabilities
├── lyric/
│   ├── LyricEngine.kt              Track change → fetch lyrics; position change → compute current line
│   ├── LyricRepository.kt          Multi-source aggregation, scoring, caching
│   ├── LyricSource.kt              Candidate / RawLyric / RawFormat / SourceAttempt / SearchOutcome contracts
│   ├── parser/
│   │   ├── LyricParser.kt          LRC (multiple timestamps / offset / enhanced tags / translation merging)
│   │   ├── KrcParser.kt            Kugou word-level KRC
│   │   ├── YrcParser.kt            NetEase word-level YRC
│   │   └── QrcParser.kt            QQ word-level QRC (legacy)
│   └── source/
│       ├── KugouSource.kt          Kugou
│       ├── NeteaseSource.kt        NetEase Cloud Music
│       ├── LrclibSource.kt         Lrclib
│       ├── KuwoSource.kt           Kuwo (plaintext mobile endpoint)
│       └── QQSource.kt             QQ Music (QRC word-level + LRC)
├── ui/
│   ├── MainActivity.kt             Compose shell + permission guidance
│   ├── Theme.kt                    Night/day theme
│   ├── components/                 AlbumBackdrop / LyricText / ColorWheel / KaraokeClock / PlayerBar
│   │   ├── AlbumBackdrop.kt        Flowing-light background (CPU compositing + mesh warp + cross fade)
│   │   └── FlowingLightFrames.kt   Per-frame compositing loop (24fps, own angle clock, freezes when paused)
│   ├── notify/NotifyLyrics.kt      Shade playback info + desktop lyrics toggle + tap-to-open
│   ├── overlay/                    OverlayController / OverlayWindow / OverlayContent
│   └── screen/                     HomeScreen / SettingsScreen / SettingsPages / AboutPage / DebugScreen
└── util/
    ├── SettingsStore.kt            All preferences (StateFlow, written to disk immediately)
    ├── TextMatch.kt                Normalisation + edit distance + token overlap + duration check
    ├── ChineseConverter.kt         Traditional-to-simplified folding
    ├── BitmapBlur.kt               Artwork downsampling and blur
    ├── ContrastColor.kt            Foreground colour from background luminance (WCAG contrast bisection)
    ├── MeshWarp.kt                 Mesh grid warp (pure CPU rasterisation)
    ├── FlowingLightSynthesizer.kt  Flowing-light three-layer rotating compositing
    └── Http.kt                     Network wrapper
```

**Layering principle**: `media` only captures state, `lyric` only fetches
lyrics, `ui` only displays; the three are decoupled through the data
structures in `data/Model.kt`.

---

## Tech stack

| Item | Version |
| --- | --- |
| Language | Kotlin 2.4.21 |
| UI | Jetpack Compose (BOM 2026.09.00) + Material 3 |
| Android Gradle Plugin | 9.4.1 |
| Gradle | 9.6.0 |
| compileSdk / targetSdk | 37.1 / 35 |
| minSdk | 26 |
| JDK | 21 |
| Component library | [moriafly/salt-ui](https://github.com/moriafly/salt-ui) 2.0.10 |
| Networking | OkHttp 4.12 + kotlinx-coroutines |
| Image loading | Coil 2.6 |
| Colour extraction | androidx.palette |

> **salt-ui is pinned to 2.0.10**: 3.0.0-beta01 requires Compose 1.12 + AGP 9.1
> + compileSdk 37, and drags in `AndroidHiddenApiBypass` (hidden APIs, which
> get apps rejected on Google Play) along with a pile of new dependencies.
> 2.0.10's aar-metadata says `minCompileSdk=1 / minAGP=1.0.0`, so it imposes
> nothing.
>
> Another note: the `io.github.moriafly:salt-ui` coordinate in this README is
> only the KMP metadata entry point and 404s if you use it directly. The real
> Android artifact is `salt-ui-android`, and you have to declare both.

---

## Building

```bash
./gradlew assembleDebug     # debug build
./gradlew assembleRelease   # release build (needs signing config)
```

Signing credentials are **not in the repo**; provide them in your local
`gradle.properties`:

```properties
RELEASE_STORE_FILE=autolyrics-release.p12
RELEASE_STORE_PASSWORD=<your password>
RELEASE_KEY_ALIAS=autolyrics
RELEASE_KEY_PASSWORD=<your password>
```

The release signing config is only applied when the credentials are present;
when they are missing it warns and falls back to an unsigned build. This is
**intentional**, so passwords never end up hard-coded in the source. See
[`BUILD.md`](BUILD.md).

CI runs on GitHub Actions (`.github/workflows/build.yml`): JDK 21 + Gradle 9.6.0
in the cloud, producing both debug and release packages and publishing them to
Releases. When signing credentials are available **the debug package is signed
with the release key too** (`debuggable` is still true), so it can be
installed over an existing release build without uninstalling first and
losing your settings and cache.

---

## Known limitations

- **Notification access is a hard prerequisite**: without it the whole capture
  path is unavailable and the app can only guide you
- **NetEase word-level coverage is limited**: genuine YRC requires logging in,
  so the public endpoint usually returns whole lines
- **Word-level lyrics depend on the player's reported duration**: position is
  interpolated from the wall clock, so sparse reports can cause slight drift
- Some ROMs (MIUI, EMUI) impose extra restrictions on background services; you
  may need to allow background running and disable power saving
- The certificate is **self-signed**, for sideloading only; it cannot be
  published to Google Play or other app stores

---

## Credits

The lyric format parsing flow was informed by open-source community
implementations (research notes in [`BUILD.md`](BUILD.md)):

| Project | Licence | What was used |
| --- | --- | --- |
| [lyswhut/lx-music-desktop](https://github.com/lyswhut/lx-music-desktop) | Apache-2.0 | KRC decryption flow (base64 → strip the `krc1` header → 16-byte key XOR loop → zlib) |
| [Robotxm/ESLyric-LyricsSource](https://github.com/Robotxm/ESLyric-LyricsSource) | GPL-3.0 | Cross-validation of KRC decryption, YRC format reference |
| [jsososo/QQMusicApi](https://github.com/jsososo/QQMusicApi) | GPL-3.0 | Reference for third-party gateway API contracts |
| [Replica0110/Lyrico-Plugins](https://github.com/Replica0110/Lyrico-Plugins) | Undeclared upstream | **Protocol** reference for the Kuwo encrypted channel and QQ QRC decryption (re-implemented in Kotlin here, no code copied) |
| [chenmozhijin/LDDC](https://github.com/chenmozhijin/LDDC) | GPL-3.0 | Kuwo protocol and the original description of `[kuwo:xxx]` word-level conversion; its `tripledes.py` is a sibling implementation of QQ QRC decryption |
| [MetrolistGroup/Metrolist](https://github.com/MetrolistGroup/Metrolist) | GPL-3.0 | Reference for the flowing background: blurred artwork with offset multi-layer sampling + a dark overlay (an independent Android-only implementation here) |

The above was used only to **understand protocols and formats**. All parsers
(`KrcParser` / `YrcParser` / `QrcParser` / `LyricParser`), the Kuwo XOR
channel and the QQ 3DES decryption are independent Kotlin re-implementations
written for this project; no source code was copied.

> These projects are also listed in the app's "About → Open-source licences"
> page, under "Lyric parsing flow referenced the following open-source
> projects". GPL-3.0 §5(d) requires that copyright notices and declarations be
> preserved; keeping them only in source comments does not constitute
> attribution to end users.

Component library: [moriafly/salt-ui](https://github.com/moriafly/salt-ui)
(Apache-2.0) &middot; Images: [Coil](https://github.com/coil-kt/coil)
(Apache-2.0)

---

## Licence

**GPL-3.0-or-later** &mdash; full text in [`LICENSE`](LICENSE).

This project uses GPL-3.0 rather than Apache-2.0 because GPL-3.0 projects were
consulted while researching the implementation approaches. Choosing GPL-3.0
avoids the conflict of "claiming Apache-2.0 while owing GPL due to derivative
relationships", and it also guarantees that derivative works stay open source.

That means:

- you may freely use, modify, copy and publish this project
- **any distributed or modified version must also be published under GPL-3.0,
  keeping this notice and the copyright information**
- this project carries **no warranty**, and the author is not responsible for
  the consequences of using it

> GPL-3.0 was also chosen to satisfy the additional terms of the
> lx-music-desktop upstream project (which explicitly require users to accept
> the licence and then use it under those terms).

Lyric content comes from third-party services; this project only provides
search and display, and stores and distributes no audio at all. Copyrighted
data belongs to the respective platforms and rights holders.
