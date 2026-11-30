---
name: spotify
display: Spotify
packages: ["com.spotify.music"]
aliases: ["Spotify", "spotify", "Shengtian"]
open: Spotify
description: Music and podcast streaming: song playback, playlists, search and library
---
## what is
Spotify is music and podcast streaming App, package name `com.spotify.music`. Supports listening to global singles, albums, self-created and recommended playlists, and various podcasts.

## interface
The bottom navigation usually has three tabs: "Home", "Search" and "Your Music Library" (some versions have four, including "Create").
- **Homepage**: The left side of the top is the avatar (enter settings and personal information), and in the middle there are "All", "Music" and "Podcasts" filter capsules; the main body is the recently played album/songlist grid and personalized recommendation stream.
- **Search page**: At the top is the search bar "What do you want to hear?", click to enter the input interface, and various browsing categories (popular, podcasts, rankings, etc.) are tiled below.
- **Your Music Library**: You can filter by "Playlist", "Podcast", "Artist" and "Album" at the top to display your favorite songs (Liked Songs), self-created playlists and followed podcasts. "+" in the upper right corner can create a new playlist.
- **Mini play bar**: Floating above the bottom navigation bar, showing the current cover, song title, artist and play/pause button.
- **Full-screen player**: The top is a large cover, the middle is the song and artist name, plus sign/heart-shaped collection icon, and the bottom is the progress bar, random play, previous song, play/pause, next song, and single cycle icons. Swipe up to expand real-time synchronized lyrics.

## Function
- **Anti-full screen occlusion and status recovery**:
  - If the full-screen player was in the expanded state when you exited last time, you may directly stay in the large-cover full-screen player when you reopen it, **obstructing the bottom navigation bar**. At this time, you must first click the downward folding arrow "v" in the upper left corner or slide down from the top to shrink the player to a mini bar at the bottom to see the search and music library entrance.
- **Accurate search and playback**:
  - Enter the song or artist name in the search bar. The results page uses the top capsule to accurately switch between "single", "artist", "playlist" and "album" to avoid making mistakes in the comprehensive results.
  - Click on the artist to enter the artist's homepage, where the "Hot Singles (Popular)" list is listed above.
- **Manage playlists and collections**:
  - Click the three-dot menu on the right side of the song to "Add to playlist", "Add liked songs", "View artist" and "View album".
  - Click "+" in "Your Music Library" to enter the playlist name and click "Create" to create a new playlist.
- **Device connection**: The device icon (speaker/monitor icon) on the minibar or full-screen page can switch the audio output device (local machine, Bluetooth headset, LAN speaker).

## Known phenomenon
- **Free Version Limitations**: Free mobile accounts (Free) that click on singles usually enter "shuffle play (Shuffle) mode" and cannot accurately click on non-recommended singles; there is an upper limit for switching songs per hour (usually 6 times), and after exhaustion, the next song button becomes inactive and grayed out.
- **Audio/Video Advertisements**: Free accounts will insert full-screen advertisements during song switching or timed playback. During the advertisement period, the progress bar cannot be skipped or dragged.
- **Premium Promotion Blocking**: Frequent pop-up windows of "Free Trial for 1 Month" or "Upgrade Premium" full-screen pop-ups, you need to click the "×" in the upper right corner or "No Need/Skip" at the bottom to exit.
- **Offline and Download**: Downloading songs/playlists for offline listening is a Premium membership function. The download switch for free accounts will be grayed out or a payment prompt will pop up.
