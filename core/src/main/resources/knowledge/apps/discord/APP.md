---
name: discord
display: Discord
packages: ["com.discord"]
aliases: ["Discord", "discord", "DC", "开黑"]
open: Discord
description: Community and voice and text chat: servers, channels, private messages and friends
---
## what is
Discord is social communication App, package name `com.discord`. Content is organized by server (Guild) and channel (Channel), and private messages (DM) and voice calls are also supported.

## interface
The bottom navigation usually has four tabs: "Server", "Private Message", "Notification", "You (Personal Information)" (some versions have independent search tabs).
- **Server and Channel Drawer**: The left side is the server list (the top is the private message entrance, the bottom is the joined server icons, and the bottom is "+" to add and "explore"). Click on the server to expand its category and channel list (#Text Channel, 🔊Voice Channel, 📢Announcement, 💬Forum).
- **Chat interface**: The top displays the current channel name (`#channel-name`) or private message object, the left is the return/drawer hamburger button, and the right is the search, notification and member list. The bottom is the input area: with attached files "+", Nitro gift, GIF, emoticon pack, and text input box "Send message to #...".
- **Private message page**: There are search and "New private message" buttons at the top, which display the online status of friends and recent private message conversations.

## Function
- **Judge current location (to prevent being misled by residual status)**:
  - Opening App often directly restores the interface when you last exited (such as a deep channel, post or private message of a specific server).
  - **Do not directly send irrelevant messages or search for irrelevant content in the channel you are currently staying in**. To send a private message, first switch to the "Private Message" tab at the bottom; to go to other servers, click the return/drawer button in the upper left corner to return to the server list and then switch to the target.
- **Find and send channel messages**:
  - Select the text channel in the server channel list to enter.
  - Type the text in the bottom input box and click Send. If you need to reply to a specific message, long press the message and select "Reply".
- **Search scope differences**:
  - The default scope of the search bar at the top of the channel is the current channel (`in:#...`) or the current server.
  - To search for people or servers globally, use the search/exploration portal in the bottom navigation.
- **Voice Channel**: Click on the voice channel and a preview panel will pop up. Click "Add Voice" to connect; there will be a green call bar at the top. Click the hang up button in the upper right corner to disconnect.

## Known phenomenon
- **Status Remaining**: Exiting and reopening will keep the last channel. To perform a new task, be sure to first look at the top title and the back button in the upper left corner, then return to the top level before navigating.
- **No permission to speak**: In read-only channels (such as announcements and rules), the bottom input box becomes "You do not have permission to send messages in the current channel" and is grayed out. Do not try to enter here.
- **Slow Mode**: A countdown bar is displayed below the input box, and messages cannot be sent continuously until the countdown reaches zero.
- **New Server Rules Confirmation**: When you first enter a new server, the message "You need to complete a few steps before speaking" often pops up at the bottom. Click "Finish" and check the box to agree to the rules to unlock typing.
- **Forums and sub-areas (Threads)**: The forum channel must be entered by clicking on the specific post topic before you can reply within the post.
- **Full screen image/file selector**: When clicking "+" to expand the media selector, pressing the return key usually closes the selector first.
