---
name: xiaohongshu.com
display: Little Red Book
domains: ["xiaohongshu.com", "xhslink.com"]
aliases: ["小红书", "Xiaohongshu", "XHS", "xiaohongshu", "xhs"]
apps: ["xiaohongshu"]
open: xiaohongshu.com
mode: desktop
description: Image, text and video note community, you can search notes and read the text, interaction number and comments
---
## what is
A content community based on user notes, which are pictures, texts or videos, including advertisements and posts asking for recommendations.

## Pages and URLs
- 搜索:`https://www.xiaohongshu.com/search_result?keyword=<编码关键词>&source=web_explore_feed`,直接打开即可。
- 笔记详情:`/explore/<笔记ID>` 并带 `xsec_token` 参数,没有 token 打不开。
- `xhslink.com` is a short sharing link.

## Function
- **Search**: The result is a card, including title, author, number of likes, cover, image, text or video type and link. There are about 20 items on the first screen. Scroll down two or three times to get to 50 or 60 items. Typically requires a valid login session.
- **Note details**: text, release time, IP location, likes, collections, number of comments, and comments (author, original words, number of likes). When you click on the card in the search results, the details layer will pop up, and the card link comes with `xsec_token`.
- **Mobile phone App**: See `xiaohongshu` for corresponding instructions.

## Known phenomenon
- Some cards have no title and display the first paragraph of the text.
- Only the first page of comments is loaded at the beginning; the number of comments displayed as 0 means there are no comments.
- Abbreviated counts such as "12,000" are displayed as is.
- Release time and update time are two fields, and some notes only display the latter.
- There are advertising cards included in the search results, not notes.
- When the service is busy, it will prompt that the network is busy, and it will usually recover after trying again after a few seconds.
