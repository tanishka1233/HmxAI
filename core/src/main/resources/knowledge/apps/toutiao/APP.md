---
name: toutiao
display: Today’s headlines
packages: ["com.ss.android.article.news"]
aliases: ["Today's Toutiao", "Toutiao", "Toutiao", "toutiao"]
sites: []
open: Today’s headlines
description: News information flow, short video and mall
---
## what is
Today's headlines are news information App, package name `com.ss.android.article.news`. There are graphic and text information streams, vertical screen videos and shopping malls.

## interface
Bottom labels: Home page, video, "+" in the middle (publish), mall, and the personal page on the far right ("not logged in" is displayed when not logged in).
- **Homepage**: The top is the search box (recommended hot words are displayed in rotation in the box) and the "Beanbao AI" on the right; the bottom row of channels: follow, recommendation, hot list, discovery, city, video, etc., and the far right is the "Listen switch". The content is a recommended information flow, and each item has a title, source, and number of comments.
- **Video**: Full-screen vertical video, switch up and down; on the top there are search buttons, channels (follow, select, recommend, find short plays), publish, and more panels; on the right are the author's avatar (add follow), like, comment, favorite, and share.
- **Mall**: The top channel is live broadcast, mall, and national subsidies. Below it is the product search box, shopping cart, and entrances for my orders, sign-in, coupons, follow stores, shopping news, etc., and then the product flow.
- **Personal page**: When you are not logged in, click to enter the login page, with "Settings" in the upper right corner.

## Function
- **Search**: Click the search box on the homepage to enter. There are return, input box, camera icon, and "Search" buttons at the top; below are recommended words, search history (with deletion), "guess you want to search", "top headlines" and "movie and TV hot lists" groups. At the bottom are the "AI search" switch, "voice search" and "incognito search mode" switches.
- **Settings**: Scan, privacy settings, dark mode, elders mode, font size, picture and text details sliding method, automatically open reading mode, clear cache, audio settings, playback and network settings, push notification settings, safe browsing settings. When not logged in, enter from the upper right corner of the login page.

## Known phenomenon
- When you are not logged in, a login page will appear when you open it ("One-click login" uses a Douyin account, and there are "other login methods"). You can turn it off by clicking "Close" in the upper left corner. You can also watch the homepage and videos without logging in.
- When you first open it, there may be App stacked with your own notifications asking "Do you allow "Today's Toutiao" to send notifications?", and the buttons are "Always allow" and "Don't turn it on yet".
- The element name of the search box is the currently rotated hot word, not the content entered by the user. The recommended words are also pre-displayed in the input box on the search page.
- The title in the homepage information flow is often split into one word and one element, and the entire title is in the outer clickable element name.
- When entering the mall, a large pop-up window may pop up to receive sign-in cash ("Connect Douyin and receive"), with a closed "×" below; no elements can be read in this pop-up window.
- The element list of the mall page basically only has the top channel and bottom label. The search box, entrance and products depend on the screen. When you are not logged in, the product prices are not fully displayed, and the bottom prompts "Log in to view product prices."
