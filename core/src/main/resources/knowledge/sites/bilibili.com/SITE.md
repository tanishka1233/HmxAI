---
name: bilibili.com
display: Bilibili
domains: ["bilibili.com"]
aliases: ["Bilibili", "Bilibili", "bilibili", "bilibili"]
apps: ["bilibili"]
open: bilibili.com
mode: desktop
description: Video website, search for actual testing, teardown, review videos and read feedback in the comment area.
---
## what is

Domestic video community with wide content coverage. 3C Digital has more videos on disassembly, reviews, and long-term use, but less on white goods, home furnishing, and maternal and infant videos. The video authors include independent reviewers, manufacturers or accounts with commercial cooperation. There is also a mobile phone with the same name App.

## Pages and URLs

- 搜索:`https://search.bilibili.com/all?keyword=<关键词>`,关键词需 URL 编码。要限定发布时间,加 `pubtime_begin_s`、`pubtime_end_s`,值是 Unix 秒级时间戳。
- Video page:`/video/BV…`. The address of the drama and column is not BV video.

## Function

- **Video Search**: Results include video link, title, and release date.
- **Video page**: Introduction text and release time; the text does not contain comments.
- **Comment area**: Comments are rendered in a separate shadow DOM, which is often not available when reading text on the entire page or scrolling the outer page. What can be read is usually the first part ranked by popularity. Each article has the author, text, number of likes, number of replies in the building, date, and whether it is pinned to the top; there is also the total number of comments on the page.

## Known phenomenon

- If the comment is not read, it may be because the comment area is closed, there are no comments, or the loading fails.
- The comment interface has a signature, and direct requests outside the page are unstable.
