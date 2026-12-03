# chiaki-ng-android

An Android-focused fork of [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng) (itself a continuation of
[Chiaki](https://git.sr.ht/~thestr4ng3r/chiaki)), a PlayStation 4 / PlayStation 5 Remote Play client.
It brings the Android app up to date with the shared library and focuses on a **stable streaming session**.
Developed for a Samsung Galaxy Z Fold; other devices were not looked at.

> **Not the official chiaki-ng.** For the desktop clients, official downloads and community, see the
> [upstream project](https://github.com/chiaki-ng/chiaki-ng). Don't use its downloads for this app or report this
> fork's problems there.

## What changed

All in [`android/`](./android); the shared library in [`lib/`](./lib) was changed only where needed, always opt-in.

- **Stability**: fixes for connect/disconnect hangs, detection of a lost connection, automatic reconnect, and a stream
  that stays up in the background and when folding the device
- **Quality**: packet loss reporting (the console never lowered its bitrate before), low-latency decoding, optional
  HDR10, statistics overlay
- **Remote play over the internet** with a PSN login
- **Gamepad** rumble and lightbar, PS home and rest mode buttons

Details, settings and build instructions: [`android/README.md`](./android/README.md).

## Status

| | |
|---|---|
| Builds (debug and signed release), installs and starts on a Galaxy Z Fold3 | yes |
| Unit tests of the shared library | 123 pass |
| Streaming from a console, reconnecting, background/fold behavior | **not verified** |
| PSN remote play, HDR10, gamepad rumble/lightbar | **not verified** |

## Download

[Releases](https://github.com/sbkang223/chiaki-ng-android/releases), built by GitHub Actions from tags `android-v*`.
They are signed with this fork's key (SHA-256 of the certificate
`5f796627ae81b5a76b6ea52166bcab92428f63ecd6088a2206d472f949f2bbd8`); a build signed with another key cannot be
installed over it.

## License

AGPL-3.0 with the OpenSSL exception, see [`COPYING`](./COPYING). Not endorsed or certified by Sony Interactive
Entertainment LLC. Thanks to Florian Märkl for Chiaki and to the chiaki-ng contributors for the library this builds on.
