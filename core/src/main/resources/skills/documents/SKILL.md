---
name: documents
display: Process PDF documents
description: Read the text of PDF, fetch it by page, view the document information, split and merge the file and hand it to the user
aliases: ["Read PDF", "PDF Convert text", "Merge PDF"]
terms: ["PDF", "Document", "Extract text", "By page", "Merge", "Split", "Scan"]
---
## entrance

Let’s first look at where the documentation is:
- Public links on the Internet: Use `web_navigate` to open them. The built-in browser can display them directly. Just read the page.
- Attachments sent by users: at `/workspace/inbox/`.
- Files downloaded from the web page: In `/workspace/downloads/`, you can use `web_downloads` to check the download record.

## steps

1. For text type PDF, use `run_bundled_script` to run `scripts/extract_pdf.py`, `source` to fill in `skills/documents`, and the file path is relative `/workspace` to write:
   - Full text:`args: ["inbox/a.pdf"]`
   - Specify page (numbered from 1, can write `3`, `1-5`, `1,4,7-9`): `args: ["inbox/a.pdf", "--pages", "1-5"]`
   - Title, author, page number and other information (JSON):`args: ["inbox/a.pdf", "--metadata"]`
   - Save long documents as text first: `args: ["inbox/a.pdf", "--out", "a.txt"]`, then use `read_file` to read in sections, or use `search_files` to find keywords.
   - If there is a password: add `--password` and password.
2. Each page in the output starts with `--- page N ---`, press it to write the page number when quoting.
3. To split, merge, and extract pages, use `run_command` to write a short paragraph Python, and call pypdf; the new file is placed under `/workspace`.
4. The completed file is handed to the user with `share_file`.

## What's easy to make mistakes

- The script exit code is 3. It prompts that there is no desirable text, indicating that it is a scanned picture of the type PDF; this machine does not have text recognition and can only see the page picture or tell the user this. When some pages have no text, the script will report these pages separately.
- The order in which tables and multi-column layouts are extracted is often messed up. Before quoting the numbers in the table, you should check the original page.
- When the page number range exceeds the number of pages in the document, the script directly reports an error. First use `--metadata` to check the page number.

## How to calculate it (verify evidence)

The given text can be mapped to the original page in the script output, and the page number is written; the handed-in file `share_file` is successful, and the number of pages and content are consistent with expectations (you can run `--metadata` again on the new file to check the number of pages).

## When to stop and hand it over to the user

When the document has a password but the user has not given it, or the user needs to decide which pages to keep and in what order to merge them, ask the user first.
