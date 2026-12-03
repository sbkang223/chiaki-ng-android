# chiaki-ng-android: the Android app

PlayStation 4 / PlayStation 5 Remote Play client for Android. It started as the Android app of the original
[Chiaki](https://git.sr.ht/~thestr4ng3r/chiaki) (last feature release 2.1.1 in 2021) and is brought up to date here
with the shared library in [`../lib`](../lib). See the [root README](../README.md) for how this fork relates to
chiaki-ng and for the current status of what has and has not been verified.

- Package: `com.metallic.chiaki`, Android 7.0 (API 24) or newer, built against API 35
- ABIs: arm64-v8a, armeabi-v7a, x86, x86_64
- Developed for a Samsung Galaxy Z Fold, nothing else was looked at

## Features

### Streaming
- PS4 and PS5, resolution 360p to 1080p, 30 or 60 fps, automatic or fixed bitrate
- H.264, H.265 (PS5), optional experimental **HDR10** (PS5, see [HDR](#hdr10-experimental))
- Hardware decoding with `MediaCodec` using low-latency settings, audio through Oboe
- Console discovery on the local network, manual consoles, wake up from rest mode, registration with PIN
- On-screen controls or touchpad only, gamepads, phone motion sensors, rumble, display modes (fit, zoom, stretch)
- **Statistics overlay**: bitrate, packet loss, round trip time, dropped frames

### Stability
This is the main goal of the fork. What the app does:

- **One owner of the native session.** Creating, stopping, joining and freeing the native session happens on a
  single dedicated thread, one session at a time, never on the main thread. A new connection only starts after the
  previous one is completely torn down.
- **Late events of a stopped session are ignored.** Every session start and stop increments a generation number and
  events of an older generation are dropped. Before, the "stopped" event of a session the app had ended itself was
  mistaken for the current one and closed the screen.
- **Lost connections are detected.** If nothing is received from the console for a configurable time (default 5 s),
  or the receive thread dies, the session ends with a clear reason instead of hanging forever. The library never did
  this, and the console kept the dead session for about 30 s, which made reconnecting fail with "already in use".
- **Automatic reconnect** with backoff (1, 2, 4, 8 s, for up to 60 s) after a lost connection, "already in use" is
  retried every 5 s for up to 45 s. A session the console ended on purpose is not reconnected. When the default network
  is lost the app does not wait for the timeout. A Wi-Fi low latency lock is held while streaming.
- **The stream stays up in the background** (home button, screen off, switching apps) for a configurable time (default
  30 s). The video decoder is released when the surface goes away and a key frame is requested when it comes back.
- **Folding and unfolding** the device or resizing the window does not recreate the screen.
- **Congestion control works.** The app never told the console about packet loss, so the console never lowered its
  bitrate. It does now, and requests a key frame after a failed FEC recovery.
- **Native cleanup**: fixes for a deadlock when the surface is removed, a mutex that stayed locked after an error in the
  audio decoder, unbounded waits and a spinning thread on codec errors, a use-after-free between the audio error
  callback and teardown, and a null dereference when the audio stream cannot be opened. The audio stream is
  reopened after a headphone or Bluetooth change.

### Remote play over the internet (PSN)
- Log in with your PSN account (Settings > PSN account), tokens are stored in a file that is excluded from backups and
  refreshed automatically
- Consoles of the account that are not reachable on the local network are listed as "Remote (PSN)" and connect through
  holepunching, no port forwarding needed
- The registration screen fills in your PSN account id after the login
- A console must be **registered locally once** first. The remote entry is matched to it by the console name, because
  the registration keys come from there.

Libcurl in the app needs a CA bundle for HTTPS, which Android does not provide as a file. The app writes one from the
system trust store to `/data/data/com.metallic.chiaki/no_backup/cacert.pem`, which is also the path libcurl is compiled
with (`third-party/CMakeLists.txt`). **If you change the application id, change that path as well**, otherwise every
PSN request fails with a certificate error.

### Controller
- Rumble and lightbar colour are sent to the gamepad that is in use (Android 12 or newer), the phone vibrates if
  there is none
- Buttons in the stream overlay: **PS** (home screen) and **Rest mode** (puts the console to sleep and ends the stream)

### Display
- Content stays clear of the status bar, navigation bar and cut-outs, which Android 15 requires (target API 35)
- The surface asks for the stream's frame rate so the display can pick a suitable refresh rate

## Settings

| Setting | Values | Default |
|---|---|---|
| Resolution | 360p, 540p, 720p, 1080p | 720p |
| FPS | 30, 60 | 60 |
| Bitrate | automatic or 2000 to 50000 | automatic |
| Codec | H.264, H.265, H.265 HDR10 (only offered if the display and a decoder support it) | H.265 |
| Keep stream in background | 0, 10, 30, 60, 120 s | 30 s |
| Connection loss timeout | 3, 5, 10, 20 s, never | 5 s |
| PSN account | log in / log out | logged out |
| Rumble, motion, touch haptics, swap cross/moon | on / off | |

The statistics overlay is switched on and off with the "Stats" switch in the stream overlay, which is shown together
with the system bars (swipe in from the edge of the screen).

### HDR10 (experimental)
Choose "H265 HDR10" as the codec. It needs a PS5, an HDR capable display (the option is hidden otherwise) and a hardware
HEVC Main10 decoder. The window colour mode is set to HDR and the decoder is told the stream is BT.2020/PQ. If the
picture looks wrong, switch back to H.265. Not verified on a real stream yet.

## Building

### Requirements
- JDK 17
- Android SDK with platform 35 and build tools, NDK `28.2.13676358`, CMake `3.22.1`
  (`sdkmanager "platforms;android-35" "ndk;28.2.13676358" "cmake;3.22.1"`)
- `protoc` and a Python with the `protobuf` module, used to generate the protocol code. If your system has none:
  ```bash
  python3 -m venv ~/chiaki-venv
  ~/chiaki-venv/bin/pip install protobuf grpcio-tools
  mkdir -p ~/chiaki-bin
  printf '#!/bin/sh\nexec %s/chiaki-venv/bin/python -m grpc_tools.protoc "$@"\n' "$HOME" > ~/chiaki-bin/protoc
  chmod +x ~/chiaki-bin/protoc
  export PATH=~/chiaki-bin:~/chiaki-venv/bin:$PATH
  ```
- The git submodules: `git submodule update --init --recursive`

### Build
```bash
cd android
echo "sdk.dir=$HOME/Android/Sdk" > local.properties     # or set ANDROID_HOME
./gradlew assembleDebug                                  # app/build/outputs/apk/debug/
./gradlew assembleRelease bundleRelease                  # APK and AAB, signed if configured, see below
```
The first build compiles OpenSSL for every ABI and takes a while.

### Signing
`local.properties` (not tracked by git) enables signing of release builds:

```properties
chiakiKeystore=/path/to/release.jks
chiakiKeystorePW=...
chiakiKeyAlias=...
chiakiKeyPW=...
```

Note that `build.gradle` then uses the same key for **debug** builds as well. An app signed with a different key cannot
be updated in place; Android asks you to uninstall it first, which deletes its data.

### Releases with GitHub Actions
[`.github/workflows/build-android.yml`](../.github/workflows/build-android.yml) builds the signed APK and AAB.

- **Run workflow** (Actions tab): builds and keeps the files as workflow artifacts
- **Push a tag `android-v*`**: also publishes a GitHub release, a tag containing `-` (for example
  `android-v1.11.0-rc1`) becomes a pre-release

```bash
git tag android-v1.11.0
git push origin android-v1.11.0
```

The files are named after the tag without its `android-` prefix (`chiaki-ng-android-v1.11.0.apk` and `.aab`). The release
notes are generated: the message of the annotated tag (`git tag -a android-v1.11.0 -m "..."`), the SHA-256 of the
signing certificate and of both files, a link to the status section of the README, and the commits since the previous
`android-v*` release.

Repository secrets used for signing: `ANDROID_KEYSTORE_BASE64` (`base64 -w0 release.jks`),
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. The workflow stops with a message naming the
missing one. Keep a backup of the keystore: if it is lost, installed apps can no longer be updated.

## Tests

The Android code has no automated tests. The changes in the shared library are covered by the unit tests in
[`../test`](../test), built and run on a desktop. That needs the library's desktop dependencies (libevent, OpenSSL,
and json-c and miniupnpc, or the two `*_EXTERNAL_PROJECT` options below), plus `protoc` as above:

```bash
cmake -S .. -B /tmp/chiaki-unit -DCHIAKI_ENABLE_GUI=OFF -DCHIAKI_ENABLE_CLI=OFF -DCHIAKI_ENABLE_ANDROID=OFF \
  -DCHIAKI_LIB_ENABLE_OPUS=OFF -DCHIAKI_ENABLE_FFMPEG_DECODER=OFF \
  -DCHIAKI_LIB_JSONC_EXTERNAL_PROJECT=ON -DCHIAKI_LIB_MINIUPNPC_EXTERNAL_PROJECT=ON
cmake --build /tmp/chiaki-unit && /tmp/chiaki-unit/test/chiaki-unit
```

## Changes in the shared library

All opt-in, the default behavior of the other clients is unchanged.

- `ChiakiConnectInfo::stream_recv_timeout_ms`: end the stream when nothing is received for this long or the receive
  thread died, new quit reason `CHIAKI_QUIT_REASON_STREAM_CONNECTION_TIMEOUT`. The check is
  `chiaki_stream_connection_recv_timed_out()` and has unit tests, including 32 bit wraparound and a receive time that
  is slightly newer than the sampled clock.
- `ChiakiConnectInfo::disconnect_resend_count`: repeat the client's disconnect message on teardown.
- `chiaki_session_go_home()` and the microphone functions are queued and sent by the control thread, like
  `chiaki_session_goto_bed()`. They used to write to the control socket from the caller's thread and raced with the
  control thread's own messages for the shared encryption counter. This one also affects the desktop client.

## Known limitations

- Not verified against a console yet, see the status table in the [root README](../README.md).
- Adaptive triggers and haptic audio of the DualSense are not supported (Android has no public API for them).
  Gamepad gyro/motion and the DualSense-specific features of the protocol are not implemented, only the phone's
  sensors are used for motion.
- Remote play over PSN needs a console that was registered locally first, and the console must allow remote play.
- No microphone support (the Opus encoder is not built into the app).
- The 5 s default of the connection loss timeout is a guess. If the stream is cut while the console shows a static
  screen, raise it in the settings and report it.
- The statistics overlay and the settings screens are not translated.

## Troubleshooting

| Problem | Cause |
|---|---|
| `Could not find protoc` while configuring | install `protoc` as described under Requirements |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | the installed app was signed with another key, uninstall it first (this deletes its data) |
| PSN requests fail with `SSL peer certificate ... not OK` | the CA bundle is missing or the application id was changed, see [PSN](#remote-play-over-the-internet-psn) |
| `RP_IN_USE` ("already in use") after leaving a stream | the console still holds the old session; the app retries for 45 s on its own |
| Build cannot find the NDK | install `ndk;28.2.13676358` or adjust `ndkVersion` in `app/build.gradle` |

## Keeping up with upstream

```bash
git remote add upstream https://github.com/chiaki-ng/chiaki-ng.git   # once
git fetch upstream && git merge upstream/main
```

The changes of this fork are limited to `android/`, a few additions in `lib/` and `test/`, and the release workflow, which
keeps merges small.

## License

AGPL-3.0 with the OpenSSL exception, see [`../COPYING`](../COPYING).
