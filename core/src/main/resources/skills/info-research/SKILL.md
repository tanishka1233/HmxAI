---
name: info-research
display: Find out something
description: Find out something clearly on the Internet: find the direction, read the original source, check with multiple parties, and indicate the source and time
aliases: ["research", "check", "help me understand"]
apps: ["xiaohongshu", "zhihu", "bilibili", "weibo"]
sites: ["zhihu.com", "tieba.baidu.com", "weibo.com", "douban.com"]
terms: ["research", "check", "understand", "background", "comparison", "reliable", "source", "latest"]
---
## entrance

First decide what you want to check: full name, region, time period, version or model. When there are duplicate names or ambiguous statements, ask the user once. While waiting for the answer, first check the parts that are not affected by this question. For conditions not given by the user (such as time range), choose a common group yourself and state which group you used at the beginning of the conclusion.

To get started, use `web_navigate` to open the search page (Baidu, Bing), or use the site search in the relevant App.

## steps

1. **Find directions**: First do two or three more extensive searches to see what opinions are available on this matter, which websites are talking about it, and whether there is an authoritative publisher. Use two to four keywords to search on the site, rather than asking questions in full sentences.
2. **Find the original source**: For the fact that the user asked directly, trace it to the place where it was first published: the publisher's own website, official announcement, original document, original text of the paper, and the page of the product or service itself. News and reprints are only used as clues. Follow the links or names they provide to find the original text.
3. **Complementary experience and negative feedback**: For real usage experience, check the community and video platforms (Xiaohongshu, Zhihu, Tieba, Weibo, B website, Douban), and for problems, check the complaint platform. Search specifically for negative words ("problems", "complaints", "shortcomings").
4. **Cross-check**: Key conclusions read in the original text from at least two unrelated sources. When the two sides disagree, look at the release time, which side is closer to the matter, and write down the disagreement itself.
5. **Write conclusions**: After each conclusion, write the source (website or publisher) and the time of the content; write what the original text said and what you inferred separately; if you have checked but not found, write down where you have checked and what is still missing.

## What's easy to make mistakes

- The abstract of the search results is not the original text, and is often truncated or outdated; use `web_read_page` to open and read the text, and see clearly which website it ended up on.
- The same press release will be reprinted by many websites. It seems that there are many sources, but in fact there is only one source.
- Promotional articles, reviews with purchase links, and anonymous revelations have low credibility and must be clearly marked when used.
- The date on the page may be the date of reprinting or updating, not necessarily the time when the event occurred.
- Not found, the page cannot be opened, or it is blocked by the login page, which only means that it was not read this time, and cannot be regarded as "no such thing".

## How to calculate it (verify evidence)

Each conclusion can refer back to a page actually read this time, with the source and time stated; key conclusions have two independent sources; weak or contradictory areas explain the reasons.

## When to stop and hand it over to the user

The content you want to see must be logged in to see, or when the next step becomes making a reservation, purchasing, or signing up, which requires the user to decide or pay for it, the results will be handed over to the user.
