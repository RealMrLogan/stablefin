# Stablefin

A Jellyfin client for Android tablets and phones that puts downloads and offline playback first. It is built for the
Fire HD 10 (2023) and runs on Android 8 and newer.

**Early version.** The checks for each release run on an emulator with Android 11, not on a real Fire tablet.

## Install

1. On the tablet or phone, download the APK file from the
   [latest release](https://github.com/RealMrLogan/stablefin/releases/latest).
2. Open the file. If Android asks, allow your browser to install apps.
3. Enter the address of your Jellyfin server and sign in.

The app updates itself from version 0.3.0 on: it looks for a new release twice a day, downloads it, and shows an
**Update** button on the home page. The first time, Android asks you to allow Stablefin to install apps. Your downloads
and settings stay. You can turn this off under Settings, About.

## What it does

- Opens on the last thing you watched, one tap from where you stopped. Below it are everything else you are in the middle
  of, streamed or downloaded, and what is on the device.
- Starts the next episode of a show 10 seconds after the last one ends, unless you cancel. Nothing starts after a movie.
- Downloads at the size you choose with a slider. The app works out the best resolution for it, or keeps the one you
  choose and says when that costs picture quality. The end of the slider is the original file, if the device plays it.
- Always saves something the device can play. The app checks the format, resolution and frame rate against the
  decoders of the device, and offers nothing beyond them. Converted downloads are H.264 with AAC stereo sound.
- Downloads whole seasons with one size per episode, and shows the total before you start.
- Carries on after a lost connection, a server restart or a killed app. Finished parts are never fetched again.
- Works without a connection, and dims what needs your server. Watch progress is saved on the tablet and sent to the
  server later. If another device watched the video more recently, that progress wins.
- Download rules: Wi-Fi only, only while charging, space to keep free, microSD card or tablet storage.
- Streams movies and episodes too. The original file plays whenever the device and the connection can handle it. Otherwise the app picks the
  quality, lowers it before playback stops, and raises it again when there is room. You can also choose one yourself.
- Goes on by itself after a lost connection, at the same place.
- Favorites, played marks and "Restart" work without a connection as well, and reach the server later.
- One player for tablets and phones, on ExoPlayer: chapters in the progress bar, preview pictures while you look for a
  place (if your library makes trickplay images, which are saved with downloads), playback details, zoom, a screen lock,
  and swipe, tap and hold gestures.

It needs a recent stock Jellyfin server (tested with 12.4) and no plugins. The account needs permission to
download and to convert video.

## How downloads work

Jellyfin does not keep small copies of your videos, so it has to convert them while you download. A converted file
cannot be resumed, because the server does not know its size or its bytes in advance. Stablefin asks for the same
conversion as HLS instead: a fixed list of short pieces, about 10 seconds each. Every finished piece stays on the
tablet, and the server can start converting again from any piece. After an interruption at most one piece is fetched again.

One conversion does not always use the whole processor of the server, so the app starts more of them, up to six, for
other parts of the video. It keeps each only if the download gets clearly faster, which leaves a busy server alone.
Transcode throttling on the server can stay on.

Conversions are always H.264. HEVC looks better at small sizes, but without a graphics chip it takes many times longer.
In Docker, its encoder cannot use more than two processor cores without extra permissions.

Original files resume at the byte where they stopped. If the file changed on the server in the meantime, the
download starts over, because the two halves would not match.

Jellyfin treats the chosen bitrate as an upper limit. Quiet videos often end up much smaller than the size you
picked, and the app says "up to" for that reason.

Jellyfin also lowers the resolution by itself at low bitrates, to 720p for anything below about 6 Mbps. There is no
setting for that, but its limit depends on the largest frame rate the app allows. Stablefin allows one frame per second and then
asks for the real frame rate, which gives the full rate at the resolution you chose. If a server ignores that, the
finished download shows the resolution it really has.

## Privacy

Stablefin talks to your server, and to GitHub to look for new versions. That request says nothing about you or your
server, and you can turn it off. Plain HTTP is allowed, because many home servers have no
certificate. On a network you do not trust, use HTTPS. The access token is sent in a header, never in an address,
and is excluded from backups.

## Building

You need JDK 21 and the Android SDK with platform 37.1.

```sh
./gradlew :app:assembleDebug      # installable test build
./gradlew :core:test              # download engine, sizes, server client
./gradlew :app:testDebugUnitTest  # library, sync, screens
./gradlew :app:lintRelease
./gradlew style                   # add --args=--format to fix what it finds
```

`LiveServerTest` runs against a real server when `STABLEFIN_TEST_SERVER`, `STABLEFIN_TEST_USER` and
`STABLEFIN_TEST_PASSWORD` are set, and is skipped otherwise. Use a test server: it changes watch progress.

Every push to `main` becomes a release if it passes the tests and a check on an emulator: the new version is installed over
the current one, has to keep the sign-in and open its main pages, and has to download a movie and play it without the server. The number of commits is the last part of its version.
The workflow signs it with the repository secrets `SIGNING_KEYSTORE_BASE64` and `SIGNING_KEYSTORE_PROPERTIES`.

For a signed release build on your own computer, create `keystore.properties` with `storeFile`, `storePassword`, `keyAlias` and
`keyPassword`. The file is ignored by Git.

- `core`: plain Kotlin. Jellyfin API, size and quality maths, the downloader.
- `app`: the Android app. Room database, WorkManager queue, Compose screens, Media3 playback.
  - `data`: the library copy, settings and the connection. Works from the database, so it needs no server.
  - `download`: the queue, the worker, storage, and what the device can play.
  - `stream`: opens streams, and chooses the quality of each piece.
  - `update`: finds and installs new versions.
  - `ui`: one file for each page and one for its model. Models get only the parts they use, never the database.
  - `Graph.kt` creates these parts and hands them out.

The Barlow typeface is used under the SIL Open Font License, see `third_party/Barlow-OFL.txt`.

## License

Stablefin is an independent project and is not affiliated with Jellyfin.

Stablefin is free software under the [GNU General Public License, version 3](LICENSE). If you publish an app based on
it, you have to share your source code under the same terms.
