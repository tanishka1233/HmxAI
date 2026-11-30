---
name: github
display: GitHub
packages: ["com.github.android"]
aliases: ["GitHub", "github"]
sites: ["github.com"]
open: GitHub
description: Code hosting and open source collaboration: repositories, issues, pull requests and notifications
---
## what is
GitHub is a developer code hosting and project collaboration platform App, package name `com.github.android`. For website knowledge, see `github.com`.

## interface
The bottom navigation contains four tabs: "Home (Home)" "Notifications (Notifications)" "Explore (Explore)" "Profile (Profile)".
- **Homepage**: Displays "My Work (My Work)" quick entry: issues (Issues), pull requests (Pull Requests), discussions (Discussions), repositories (Repositories), organizations (Organizations), stars (Starred). Below is the fixed top warehouse (Pinned).
- **Warehouse page**: The top displays the warehouse owner/name and branch switcher (Branch); the bottom has "Code (Code)", "Issue (Issues)", "Pull Request (Pull Requests)" and "Discussion (Discussions)" tabs.
- **Notification page**: Classified by Inbox (Inbox), Saved (Saved), Completed (Done), you can quickly swipe to mark the notification as Done or view it later.
- **Pull request (PR) and issue (Issue) details**: display title, status logo (Open, Merged, Closed), sender and timestamp, timeline conversation, review status (Reviewers), check run (Checks). PR The details page includes "File Changes (Files Changed)" and "Submit (Commits)".

## Function
- **Browse code and branches**:
  - After entering the warehouse, click the branch drop-down menu to switch to a specific development branch or Tag. Click the directory in the file tree to drill down, and click the source code file to read the rendered code or Markdown description.
- **Processing and Reply Issue/PR**:
  - Type the reply text in the comment box at the bottom of Issue or PR and click "Comment" to submit.
  - The maintainer clicks "Close issue" at the bottom to close the issue; when the PR interface meets the merge conditions and CI is all green, he can click "Merge pull request" and confirm the merge.
- **Two-factor authentication (2FA / GitHub Mobile)**:
  - When logging in GitHub on the computer, the mobile phone often pops up a full-screen "Are you trying to log in?" with a double-digit matching verification. You need to click on the number on the phone screen that is consistent with the computer to complete the authorization.

## Known phenomenon
- **Status Remaining**: Exit and reopen often staying in the last view of a specific Issue or a certain line of code Diff. Click "←" in the upper left corner to return to the warehouse homepage layer by layer.
- **CI Check folding**: If the Checks module of PR contains multiple automated workflows, only the summary status will be displayed (such as "13/14 passed"). You need to click on the entire row to enter the secondary page to see which one failed.
- **Merge method selection**: When clicking Merge pull request, if the warehouse supports multiple merge strategies, "Create a merge commit" "Squash and merge" will pop up "Rebase and merge" menu, please pay attention to select the target mode.
