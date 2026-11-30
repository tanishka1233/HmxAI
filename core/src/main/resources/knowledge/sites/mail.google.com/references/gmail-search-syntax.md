# Gmail Search syntax

This can be entered into the search box at the top, or encoded and placed after `#search/` in the address. Multiple conditions are separated by spaces and must be met at the same time.

| What do you want to check | How to write |
|---|---|
| Location | `in:inbox`, `in:sent`, `in:drafts`, `in:trash`; `in:anywhere` Check even spam and deleted |
| Status | `is:unread`, `is:starred`, `is:important` |
| Tags and categories | `label:work`, `category:promotions`, `category:social` |
| Sender, Recipient, Cc | `from:alice@example.com`, `to:`, `cc:` |
| Topic | `subject:invoice` |
| Attachments | `has:attachment`; `filename:pdf` By attachment name or type |
| Size | `larger:5M`, `smaller:1M` |
| Relative time | `newer_than:7d`, `older_than:30d`; unit d days, m months, y years |
| Absolute date | `after:2026/02/01`, `before:2026/03/01` |
| Either satisfies | `from:alice OR from:bob` |
| Exclude | `-from:noreply@` |
| Group | `(from:alice OR from:bob) subject:meeting` |
| Whole sentence | `"exact phrase"` |

Example: Unread emails in the last day, excluding promotional categories: `is:unread newer_than:1d -category:promotions`
