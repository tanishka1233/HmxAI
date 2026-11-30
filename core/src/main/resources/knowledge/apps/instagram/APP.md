---
name: instagram
display: Instagram
packages: ["com.instagram.android"]
aliases: ["Instagram", "instagram", "IG", "ins", "Photo wall"]
sites: ["instagram.com"]
open: Instagram
pace: careful
description: Pictures and Reels Short video social networking: information flow, stories, exploration and private messages
---
## what is
Instagram is a global picture and short video social platform App, package name `com.instagram.android`. For website knowledge, see `instagram.com`. Since the platform has a strict anti-crawling mechanism, browsing needs to be at a moderate pace (`pace: careful`).

## interface
The bottom navigation contains five tabs: "Home (Feed)" "Search and Explore (Explore)" "+ (Create)" "Reels Short Video" "Profile (Profile)".
- **Homepage (Feed)**: The left side of the top is the Instagram header, and the right side is the notification heart shape and private message chat entrance (paper airplane/Messenger icon). At the top is a horizontally scrolling "Snapshot (Stories)" circular avatar bar; the main body is a single-column image/text/video information stream.
- **Post card**: The top is the publisher's avatar, username, location and three-point more menu; the middle is single image, multi-image carousel (with a small dot indicator at the bottom) or video; the bottom is arranged with heart-shaped likes, bubble comments, paper airplane sharing, bookmark saving, and below it is the number of likes, text Caption and "View all X comments".
- **Explore Page**: A grid of popular pictures and short videos, with a global search box at the top.
- **Reels Interface**: Full-screen immersive vertical video stream, with vertical likes, comments, shares, favorites and audio entry on the right.
- **Private message (Direct Messages)**: Enter from the paper airplane in the upper right corner of the homepage, including the recent conversation list, follower active circle and search box.

## Function
- **Anti-status residue and level return**:
  - If you stay in the full-screen Reels play page or in-depth private message conversation when opening App, the bottom navigation may be hidden. You need to click the return arrow "←" in the upper left corner or press the system return key to exit the current module and return to the main homepage.
- **Browse Stories (Stories)**:
  - Click on the avatar circle to enter the story. Each story will automatically cut to the next one after being displayed for a few seconds; tap the right half of the screen to quickly jump to the next one, tap the left half to go back to the previous one; swipe down from the top to close the story.
- **Multiple picture carousel browsing**:
  - When you encounter a carousel post with a small dot indicator (Carousel), you need to **swipe horizontally to the left** in the image area to browse multiple subsequent images or accompanying videos.
- **Interaction and Comments**:
  - Double-click the picture or click the heart icon to complete the like; click the bubble icon to slide out the comment drawer, write a reply in the bottom input box and click "Publish".

## Known phenomenon
- **Screenshot strategy and all-black anti-confusion (FLAG_SECURE)**:
  - Most regular information streams and public posting pages can read images normally on most models, and you can try screenshots and visual analysis as usual.
  - However, when private messages are burned after being read (Vanish Mode), media is played once (View Once), or in the strict privacy mode of some models, the system will enable `FLAG_SECURE` anti-screenshot protection, causing screenshots to appear completely black.
  - **Don’t be confused if you encounter a completely black screen, and don’t misjudge it as a crash or freeze**: At this time, you can seamlessly switch to reading accessible node text (`interfaces`) to identify interface elements and text content, or directly press the return key to exit the protected interface. A single media screenshot in a private message may also remind the other party. Do not trigger it unless necessary.
- **Frequency Control and Risk Control (Pace Careful)**: Continuous high-speed likes, frequent fast swipes, or sending a large number of private messages in a short period of time will trigger the "Please try again later" operation to be blocked and blocked, and there should be an interval between operations.
- **The private message entrance is not in the bottom bar**: Instagram There is no independent private message label in the bottom bar, and the private message entrance is fixed in the upper right corner of the homepage. If you are not currently on the home page tab, you must first switch to the first "Home" tab at the bottom to see the private message entrance.
- **Save login information and contact synchronization pop-up window**: After logging in or updating, the full-screen prompt "Do you want to save your login information?" or "Find your Facebook friends" often pops up. You need to click "I will talk about it later / Not Now" to skip it.
- **Full-screen posting mode**: Click the "+" in the middle to enter the full-screen camera or gallery selector. You need to click the "×" in the upper left corner to cancel and exit.
