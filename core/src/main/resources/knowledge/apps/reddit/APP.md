---
name: reddit
display: Reddit
packages: ["com.reddit.frontpage"]
aliases: ["Reddit", "reddit", "Reddy"]
open: Reddit
description: Community forum: sections, posts, voting, comment replies and private messages
---
## what is
Reddit is a global community forum and content aggregation App, package name `com.reddit.frontpage`. Content is organized by sections (Subreddit, prefix `r/`), and users accumulate community reputation (Karma) through postings, likes and dislikes, voting, comment replies, and follow-up interactions.

## interface
The bottom navigation contains five tabs: "Home (Home)" "Community (Communities)" "+ (Create Post)" "Chat (Chat)" "Inbox (Inbox)".
- **Homepage**: On the left side of the top, you can switch between "Home (custom follow)", "Popular (popular)" and "Watch (video stream)"; on the right side is the search magnifying glass and personal avatar. The post card displays the section name (`r/...`), poster, publishing time, title, text or picture/video, like and dislike voting buttons (Upvote/Downvote), total number of comments and shares.
- **Community List**: You can view "Recently Visited", "Joined Communities" and "Self-created Favorites (Custom Feeds)". When entering a specific section, there is a section banner, introduction, number of members and a "Join (Join)" button at the top.
- **Post details page**: Click the card to enter. The top part is the complete post text or full-width media, the bottom part is the sorting switch (Best, Top, New, Controversial), and the bottom half is a multi-level nested comment tree. There is a folding vertical line on the left side of each comment, and below it are likes, dislikes, replies (Reply) and shares.
- **Post Editor**: Click the "+" in the bottom bar to enter. The top is the section selector "Select a community", the bottom is the post type selection bar (text Text, image Images, video Video, link Link, vote Poll), the middle is the title and text box, and the bottom is "Add tags and flair" (tag) and NSFW, Spoiler switches, the upper right corner is the "Next / Post" publish button.

## Function
- **View, Like, Dislike and Vote (Upvote/Downvote)**:
  - Posts and comments are equipped with up and down arrows: click the up arrow (Upvote) to turn orange to indicate approval; click the down arrow (Downvote) to turn purple to indicate opposition; click the lit arrow again to cancel the vote.
- **Full process of posting (Create a Post)**:
  - Click the "+" in the bottom bar, search and select the target section at the top "Select a community".
  - Enter the required "Title (title)"; type the text, add an image or paste an external link according to the selected type.
  - **Add required Flair tags**: Many sections require mandatory tags. If "Next" or "Post" in the upper right corner are grayed out, you need to first click "Add tags and flair" to select one from the tag list that slides out at the bottom (such as Discussion, News etc.) and click "Apply" to apply, the button will light up.
  - Click "Post" in the upper right corner to send.
- **Post main post comments and hierarchical replies (Comment & Reply)**:
  - **Comment on post**: Enter content in the permanent "Add a comment" text box at the bottom of the post details page, and click the blue paper airplane/arrow on the right to send it out.
  - **Reply to other people's comments**: Click the "Reply (reply)" button with the arrow under the specific comment card, compose and send it in the pop-up reply box, and generate a tree-like nested reply.
  - **Collapse comment tree**: Touch the comment text or long press to collapse the comment and all its subordinate replies into one line, making it easier to quickly skip to the next independent main comment.
- **Methods and operations to accumulate Karma (reputation points)**:
  - Reddit Points are divided into post points (Post Karma) and comment points (Comment Karma).
  - To accumulate points for new accounts, the first choice is for public sectors with low participation thresholds (such as `r/AskReddit`, `r/casualiama`, `r/aww`). Write constructive and highly resonant comments below active discussion threads (sorted by Rising or Hot to get Upvote, or share high-quality graphic content in sections that allow new users.
- **Search Scope**:
  - 首页搜索为全站全局搜索;进入具体板块后,搜索栏前缀显示 `r/板块名`,搜索仅限制在当前社区的历史帖子与评论中。

## Known phenomenon
- **Status Residual**: If you stayed in a certain post or deep comment area when you exited last time, you will be directly returned to that post when you reopen it. You need to press "←" in the upper left corner to return to the upper section or home page.
- **Adult and spoiler content mask (NSFW / Spoiler)**: Content involving sensitive or spoiler content is Gaussian blurred by default. The card is marked with "18+" or "Spoiler". You need to click the "Yes / View" in the middle to confirm to remove the blur.
- **New account and Karma threshold**: Strict sections (such as specific transactions, questions or technical sections) have registration days or minimum Karma filtering rules. Posts that do not meet the standards will be automatically removed by the AutoModerator robot, and a private message will be sent to Inbox to explain the reasons.
- **Rating and notification pop-up window**: In-app guidance cards such as "Rate Reddit" and "Enable notification" frequently pop up. You need to click "Not now" "No thanks" to close it.
