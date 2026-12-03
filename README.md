# chiaki-ng-android

An Android-focused fork of [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng), the continuation of
[Chiaki](https://git.sr.ht/~thestr4ng3r/chiaki), an open source PlayStation 4 / PlayStation 5 Remote Play client.

This fork brings the Android app, which had stayed at the state of the original Chiaki project, up to date with the
shared protocol library and concentrates on **a stable streaming session** (connecting, disconnecting and
reconnecting without the app or the console getting stuck) on a modern Android device. It is developed for a
Samsung Galaxy Z Fold; other devices have not been looked at.

> **This is not the official chiaki-ng.** It is an independent fork. For the desktop clients and for the official
> chiaki-ng downloads, documentation and community, go to the
> [upstream project](https://github.com/chiaki-ng/chiaki-ng). Do not use the upstream download links for this app, and
> do not report problems of this fork there.

## What this fork changes

Everything is in the Android app under [`android/`](./android). The shared C library in [`lib/`](./lib) was changed
only where the app needs it, and every change is opt-in so the other clients keep their behavior.

- **Stability**: fixes for the known ways the app or the console could get stuck on connect/disconnect, detection of
  a lost connection within seconds (it was never detected before), a stream that is kept while the app is in the
  background or the device is folded/unfolded, and automatic reconnecting after a dropped connection.
- **Network and video quality**: packet loss is reported to the console again (it never lowered its bitrate before),
  low-latency decoder settings, frame rate hint for the 120 Hz display, an optional HDR10 mode and a statistics overlay.
- **Remote play over the internet** with a PSN login (holepunching), without port forwarding.
- **Controller**: rumble and lightbar on the gamepad that is in use, buttons for the PS home screen and rest mode.

The details, the settings and how to build the app are in [`android/README.md`](./android/README.md).

## Status

| | |
|---|---|
| Builds (debug and signed release, 4 ABIs, 16 KB page size) | yes |
| Installs and starts on a Galaxy Z Fold3, settings screens work | yes |
| Unit tests of the shared library (desktop build) | 123 pass |
| Streaming from a console, reconnecting, background/fold behavior | **not verified yet** |
| Remote play over PSN (login, console list, holepunch) | **not verified yet** (the HTTPS part is) |
| HDR10, gamepad rumble/lightbar | **not verified yet** |

Treat everything marked "not verified" as untested code.

## Download

Releases of this fork are built by GitHub Actions and published on this repository's
[Releases](https://github.com/sbkang223/chiaki-ng-android/releases) page (tags `android-v*`). They are signed with a
key of this fork; the SHA-256 fingerprint of the signing certificate is

```
5f796627ae81b5a76b6ea52166bcab92428f63ecd6088a2206d472f949f2bbd8
```

A build signed with another key cannot be installed over this one, and the other way around.

## Repository layout

This repository is a fork of upstream and still contains all of its code (the shared library, the desktop clients and
others). That code is not documented here and is not what this fork is about; see the upstream project for it.
The Android specific parts are:

| Path | Content |
|---|---|
| [`android/`](./android) | the Android app (Kotlin and JNI) |
| [`lib/`](./lib) | shared protocol library, built into the app |
| [`test/`](./test) | unit tests of the library |
| [`.github/workflows/build-android.yml`](./.github/workflows/build-android.yml) | CI build and release of the app |

## Keeping up with upstream

```bash
git remote add upstream https://github.com/chiaki-ng/chiaki-ng.git   # once
git fetch upstream
git merge upstream/main
```

Changes of this fork are limited to `android/`, a few additions in `lib/` and `test/`, and the workflow above, which
keeps merges small.

## Disclaimer

This project is not endorsed or certified by Sony Interactive Entertainment LLC.

## License

Like Chiaki and chiaki-ng, this project is licensed under the GNU Affero General Public License version 3 with the
OpenSSL exception, see [`COPYING`](./COPYING) and [`LICENSES/`](./LICENSES).

## Credits

- [Florian Märkl (thestr4ng3r)](https://git.sr.ht/~thestr4ng3r/chiaki) for the original Chiaki and its Android app
- the [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng) contributors for the shared library, remote play over PSN
  and the many protocol fixes this fork builds on
