# Shardly

(Called SwiftGet until December 2026.)

An Android download manager.

- **Split downloads:** each file is cut into parts (1 to 16, default 8) that download over separate connections at the same time. When a connection finishes early it takes over half of the slowest part, so all connections stay busy to the end. Pauses, lost networks and app restarts resume from where each part stopped.
- **Add menu:** Add link, From clipboard, Import from text file (every link in a .txt file), and Open .torrent file. You can also share a link, some text or a .torrent file to Shardly from any app, or tap a magnet link in the browser.
- **Torrents:** magnet links and .torrent files, through libtorrent (libtorrent4j). Finished torrents are copied to Download/Shardly. A torrent's page has Details, Status, Files, Trackers and Peers tabs: pick which files to fetch and their priority, download in order or first and last pieces first, limit that torrent's download and upload speed, and reset its peer connections without losing what is downloaded. A magnet link or .torrent file for a torrent already in the list updates that entry instead of adding a second one.
- **Torrent privacy (Settings › Torrents):** "Torrents only over a VPN" holds every torrent while no VPN is connected and ties its connections to the VPN's address, so a dropped VPN doesn't fall back to the normal network. "Require encryption" only connects to peers that encrypt. Sharing finished torrents is off unless you turn it on. Shardly has no VPN of its own, and ordinary (non-torrent) downloads aren't held.
- **Queue:** up to 1 to 6 downloads at a time; the rest wait. Optional Wi-Fi only.
- **Download file window:** before a link starts you see whether it can resume, a referrer page field, the name and extension, the size, free storage, the save folder (recent folders or pick any folder), and options: Wi-Fi only, Retry, Use proxy, Hidden file, the multi-part method and its part count. Add puts it in the list without starting; Start starts it.
- **Folders:** Shardly's own data (download list, settings, .torrent copies, torrent pieces still downloading) stays in the app's private storage. Downloaded files go to Download/Shardly, sorted into Videos, Music, Images, Documents, Apps, Archives, Torrents and Other, or to any folder you pick in Settings › Download folder or per download.
- **App updates:** Settings › App updates checks this repository's GitHub Releases and installs the newest build (Android asks you to confirm). A private repository needs a read-only token pasted there.

## Builds

Every push runs `.github/workflows/build.yml`: unit tests, then a release APK. Pushes to `main` also publish a GitHub Release named `v1.0.<build number>`, which the in-app updater reads.

### Signing key

To let new builds install over old ones, the APK must always be signed with the same key. Add a repository secret `KEYSTORE_PASSWORD` (Settings › Secrets and variables › Actions) with a long password (at least 12 characters; 20+ is better) and keep a copy somewhere safe. The next build of `main` makes the key once, locks it with that password and saves it as `release.p12` on its own `signing-key` branch (main only takes pull requests); later builds reuse it. Until then, builds use a throwaway key.

## Code

- `data/HttpDownloader.kt`: split downloads (byte ranges, work stealing, resume).
- `data/TorrentEngine.kt`: torrents.
- `data/DownloadEngine.kt`: the queue.
- `data/Updater.kt`: in-app updates.
- `service/DownloadService.kt`: keeps downloads running in the background.
- `ui/`: Jetpack Compose screens.
