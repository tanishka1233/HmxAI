---
name: netflix
display: Netflix
packages: ["com.netflix.mediaclient"]
aliases: ["Netflix", "netflix", "NETFLIX", "NETFLIX"]
open: Netflix
description: Movie and TV series streaming: movie search, series selections and my playlist
---
## what is
Netflix is a global film and television streaming media playback platform App, package name `com.netflix.mediaclient`. Provides online streaming and offline downloading of movies, TV series, documentaries and animations.

## interface
The user profile selection page "Who is watching? (Who's watching?)" often appears when opening or switching apps for the first time.
- **Home Page (Home)**: The permanent capsule navigation of "Dramas", "Movies" and "Categories" is located at the top. The upper right corner is the screencast icon and search magnifying glass. The posters of currently featured blockbusters are displayed right above; the main body displays "Continue watching (Continue Watching)", "Popular Collection", "Today's Top 10 List" and "My Movie List (My List)" in order.
- **Bottom Navigation**: Includes "Home", "Popular & Latest (New & Hot)" and "My Netflix (including download content and playlist)".
- **Video details page**: The top is the trailer or poster image, and the bottom is arranged with the film name, release year, rating logo, season number, and resolution (HD/4K), followed by two large black and white buttons: white "Play (Play)" and gray "Download (Download)". The lower part of the details page has a selection of drama series (select drop-down menu by season), similar works and cast and crew information.
- **Full-screen player**: Tap the screen to bring up the control bar: pause/play, rewind 10 seconds, fast forward 10 seconds; the bottom is a progress bar; the lower toolbar provides "Lock", "Episode List", "Audio and Subtitles (Audio & Subtitles)", "Playback Speed ​​(0.5x to 1.5x)" and "Next Episode".

## Function
- **File Selection (Profile) Navigation**:
  - If you stay in the file selection grid after opening, you need to click on the target user's avatar to enter the home page of the configuration. If the file is set with a 4-digit security code PIN, you need to enter PIN on the numeric keyboard to unlock it.
- **Search videos and genres**:
  - Click the search magnifying glass in the upper right corner and enter the original Chinese or English title of the film, as well as the name of the actor or director. Search results are displayed in a poster grid.
- **Anthology and Season Change**:
  - Scroll down to the "Episodes (Episodes)" area on the TV series play page, click the "Season 1" drop-down menu to switch to the target season, and then click on the specific episode row to start playing.
- **Set audio and subtitles**:
  - Click "Audio and Subtitles" in the playback control bar to slide out the options panel and check the target original soundtrack (such as English 5.1) and the target subtitles (such as Simplified Chinese). After setting, click Apply in the upper right corner.

## Known phenomenon
- **DRM Black screen in screen recording (FLAG_SECURE)**: Due to digital copyright protection, the video playback area appears as a completely black screen in accessible screenshots. **This is a normal protection phenomenon, do not misjudge it as a loading failure or crash**. The control interface relies on the control element tree and screen operations to complete.
- **Exit the play page**: In full-screen playback mode, press the system return key or click the left arrow "←" in the upper left corner to exit the player and return to the video details page.
- **Offline download restrictions**: Some videos do not have download buttons due to authorization reasons; "Only Wi-Fi downloads" may be prompted under the mobile network, which is a system protection.
