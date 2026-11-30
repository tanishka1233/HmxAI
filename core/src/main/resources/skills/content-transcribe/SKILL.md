---
name: content-transcribe
display: Organize the content into text
description: Organize videos, podcasts, and articles into text: summarize, divide into chapters, extract quotations, or rewrite them into articles
aliases: ["Summary video", "Organize podcast", "Article summary", "Extract subtitles"]
apps: ["bilibili", "xiaohongshu"]
sites: ["youtube.com", "xiaoyuzhoufm.com"]
terms: ["Abstract", "Summary", "Transcription", "Subtitles", "Podcast", "Chapter", "Key Points", "Quote", "Transcript"]
---
## entrance

Ask first which outcome you want: a full text transcript, an abstract, chapters, citations, or a rewritten article. When the user isn't talking, make a five- to ten-sentence summary.

The text is taken from where the content is: for articles, read the main text of the webpage; for videos, take the subtitles or transcripts in the introduction; for podcasts, check the program page to see if there are transcripts or program notes. If there is only audio, first use `audio_transcribe` to transcribe (`/workspace/inbox/` or a downloaded file); this tool is not provided, indicating that the user has not configured the service provider's transcription model, and then asks the user to provide a transcript or subtitle file.

## steps

1. **Get full text**: Use `web_read_page` to read the page text; use `/workspace/inbox/` to read subtitles or transcript files sent by users; use `read_file` to read; use `audio_transcribe` to transcribe only audio.
2. **Reading in segments**: Read the content in several paragraphs for a long time, leaving a little overlap between paragraphs. Remove duplicates after reading and make sure there are no missed paragraphs from beginning to end.
3. **Write in the required form**: See `references/transcript-output-formats.md` for writing methods and examples of various forms. Read it before writing. The skeleton of the abstract is: a summary of one or two sentences; a list of three to eight topics in order of appearance, each with an approximate starting time and two or three sentences of content; and finally a list of ideas, numbers, and books or works mentioned that are worth recording.
4. **Write in the language of the original content**. If the user has other requirements, the user's request shall be followed.
5. **Reread**: After writing, read it again against the original text: is the order correct, are there any missed topics, and can the time and citations be found in the original text.

## What's easy to make mistakes

- The subtitles are only text. The charts, demonstrations and words on the screen cannot be read. When I write, I cannot say that I have seen the screen.
- Automatically generated subtitles often have typos and sentence segmentation errors. Proper nouns, names and numbers must be checked against the context or introduction.
- The time is estimated based on the position of the subtitles, so just write "about the 23rd minute", not accurate to the second.
- Passages that are inaudible or have missing subtitles must be marked and not rewritten.

## How to calculate it (verify evidence)

The results cover all paragraphs of the original content; each quotation and time can be found in the retrieved subtitles or text.

## When to stop and hand it over to the user

The content requires login or payment to view, or only audio, `audio_transcribe` is not provided/the transcription fails, tell the user what is missing, and ask the user to provide a transcript.
