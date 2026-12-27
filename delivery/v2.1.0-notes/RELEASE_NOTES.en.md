## YingXia v2.1.0 · Portrait fullscreen and live scrubbing

Drag across a video and the seek bar now follows your finger along with the time preview, even when the controls are hidden. Release to seek once or cancel to return to the actual playback position. Paused videos stay paused. This works in both the library and the vault.

### Playback

- **Portrait and landscape fullscreen** — The fullscreen button follows the video's aspect ratio. Use the orientation button at the top to switch without losing your place.
- **Swipe through the queue** — In portrait fullscreen with multiple videos, swipe up in the center for the next clip or down for the previous one. The edges still adjust brightness and volume. Locking the controls or zooming in disables clip switching.
- **Open from a file manager** — Choose **Open with → YingXia** to play a local video from the beginning without saving history. Select **Always** if Android offers it. If your gallery uses its own player, try the file manager or the Share menu.
- **Jump to a time** — Tap the elapsed time next to the seek bar and enter a timestamp.

### Library and privacy

- Search and import share one row. Find folders by pinyin initials or use the new **Unwatched** filter. Narrow screens switch to one column when text is large.
- Fixed a race that could let a pending request resume playback after pausing or locking the vault. Cached thumbnails are cleared when access is revoked.

### Download and upgrade

[Offline Core APK (recommended)](https://github.com/QAQ-cmyk/yingxia-player/releases/download/v2.1.0/YingXia-2.1.0.apk) · [Self-Hosted Sync APK](https://github.com/QAQ-cmyk/yingxia-player/releases/download/v2.1.0/YingXia-2.1.0-sync.apk) · [Source ZIP](https://github.com/QAQ-cmyk/yingxia-player/releases/download/v2.1.0/YingXia-2.1.0-source.zip) · [SHA-256 checksums](https://github.com/QAQ-cmyk/yingxia-player/releases/download/v2.1.0/SHA256SUMS-2.1.0.txt)

Requires Android 8.0 or later. Offline Core has no internet permission. The optional Sync edition has a separate package ID and uses network access to connect to your own server.

**Install the same edition over your existing app. Do not uninstall or clear app data first, as this can erase your local vault and playback history.** The preview build and the two release editions keep separate data.
