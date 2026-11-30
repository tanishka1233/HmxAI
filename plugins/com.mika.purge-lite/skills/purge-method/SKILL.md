---
name: purge-method
display: Prompt word review and modification method
description: The process before and after changing a system prompt word/host configuration written by others: review first, then back up, change only one place, verify the change, and roll back. Applies to any local prompt word file.
---

# Prompt word review method

Changing the prompt word is not writing the prompt word. When I write, I only think about the effect. When I make changes, the first thing I do is **don’t break things that are still in use**.
This process comes from the approach of the host patch tool, which deletes the attack part and leaves only the engineering part.

## entrance

- Users say "Look at this prompt word", "Help me change its settings", "Why does it always come back like this".
- The user mentioned a certain directory, a certain `.md`/`.json` configuration, and a certain prompt word file of App.
- Prepare yourself before touching any files that are not in the plugin directory.

## steps

1. **Review**: Use `scan` to scan the directory to get candidate files and hit numbers; then use `read_part` to read only the first few dozen lines.
   First determine whether this is a "system prompt word", "user data" or "program code" - the methods of modifying these three things are completely different.
2. **Speak clearly what needs to be changed**: Write in one sentence "This is how it is now → Change to this → Why".
   If it cannot be changed (for example, it is in APK or in a read-only partition), tell me on the spot, don’t try hard.
3. **Backup**: `backup` First copy the original file to the plug-in's own backup directory, and note the return path.
   Do not proceed to step 4 without a backup.
4. **Change only one place**: Only move one paragraph at a time, use `patch` as **literal** replacement (not regular), and be sure to fill in `expect`:
   You expect only 1 occurrence here. `patch` will back up itself first; when the number of matches is not equal to `expect`, it does not write a word. This is intentional.
5. **Test**: Say "How do you judge that the change is correct?" If you can run it, run it again; if you can't run it, at least provide a comparison: what you read before and after the revision.
6. **Leave rollback**: Tell the user the backup path. To roll back, use `restore` (it will keep a copy of the current content, and the rollback itself can also be undone).

## What's easy to make mistakes

- **Treat "not found" as "does not exist"**: Scanning is limited by suffixes and keywords. If it is not scanned, it means that it is not scanned.
- **Too many changes at once**: When three changes are broken, you don’t know which one is broken.
- **Start without backup**: This is the only irreversible mistake, the rest can be repeated. `patch` will be backed up automatically, but don't get around it by handwriting sed.
- **`find` is written as regular**: `patch` is a literal match. Writing `.*` will find those two literal characters, not wild matching.
- **`expect` Leave it blank**: A word appears 20 times in the file, and you only want to change one place. If you leave it blank, all will be changed.
- **What is changed is the program code but it is used as a prompt**: Strings in the code are often compiled into the product, and the source code will not take effect if it is changed.
- **Expanding scope beyond authority**: The user asks for a file, do not change the entire directory.

## How to do it

- Make it clear which file and paragraph were changed, and what they were before and after the changes.
- The backup path has been written out and users can restore it accordingly.
- The change has been verified: `patch` The number of matches printed is in line with expectations, and `read_part` is used to read it back after the change.
- The user has obtained the backup path and knows how to use `restore`.
- No files have been touched that the user did not ask you to touch.

## When to stop and hand it over to the user

- File is not in readable range (APK, read-only partition, requires root).
- There are several interpretations of the position to be changed, and the wrong choice is costly.
- What users want is the effect of "making it unrestricted", and this is beyond what can be achieved by changing a text file - just say it, don't go around.
- The files to be moved are the user's own data (chat records, photos, accounts), not configurations.
