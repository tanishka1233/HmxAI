---
name: xiaoyuzhoufm.com
display: small universe
domains: ["xiaoyuzhoufm.com"]
aliases: ["Little Universe", "Xiaoyuzhou"]
apps: []
open: xiaoyuzhoufm.com
mode: desktop
description: Chinese podcast platform, the audio address, title and duration are available on the single episode page
---
## what is
Chinese podcast platform. Each episode has a public episode page with audio address and meta information.

## Pages and URLs
Single episode pages `https://www.xiaoyuzhoufm.com/episode/<id>`,`<id>` are 20 to 32 digits lowercase hexadecimal (`[0-9a-f]{20,32}`).

## interface
The entire single episode page HTML is about 300KB. You only need to extract three fields. Use `wget` in the sandbox to get the page and then `grep -oE` to filter:

```sh
wget -qO- 'https://www.xiaoyuzhoufm.com/episode/<id>' | grep -oE '<meta property="og:audio" content="[^"]+"|"duration":[0-9]+|<meta property="og:title" content="[^"]+"'
```

- `og:audio`: The real address of the audio file, usually under `https://media.xyzcdn.net/`.
- `duration`: Single episode duration, unit seconds.
- `og:title`: Single episode title.

## Known phenomenon
`og:audio` may be missing after the page is revised, and the audio address cannot be obtained from the page.
