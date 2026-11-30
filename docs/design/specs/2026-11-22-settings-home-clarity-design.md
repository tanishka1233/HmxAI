# Set up a simplified design for homepage information

## Goals and Reasons

Set the homepage to only be responsible for entrance navigation and current status display, reduce the number of permanent subtitles that repeat the title and list the content of the details page, and avoid text wrapping and line height expansion. User has confirmed homepage orientation in local demo.

## range

- Only modify the entrance to the settings homepage and the "Everything is ready" success status card.
- Remove the static subtitles of the 16 entrances on the homepage; the success status card no longer displays "Model configured·Mobile operation available".
- Keep all entries, groups, icons, click callbacks, switches, status capsules, end-of-line dynamic values ​​and version numbers.
- The exception status card continues to display the specific problem, handling instructions, and a repair button.

## non-target

- Do not modify task running, advanced and other second- and third-level pages.
- Does not change the shared interface or default styles of list rows, status cards.
- String resources are not deleted; the same copy may still be used by other pages.
- No adjustments to navigation structure, font size, spacing, colors or icons.

## Implementation method

Omit the static subtitle at each list line call point on the homepage instead of hiding the subtitle globally. The "Everything is ready" status card only passes in an empty subtitle if there are no problems; if there are problems, it keeps the existing StatusCopy.banner content. This limits the changes to the homepage and does not affect other callers.

## Verify

Added Compose test to cover all optional home page entrances and assert that the static subtitle disappears; existing tests continue to verify dynamic status, navigation, switches and exception repair prompts. Run the `SettingsScreenTest` real-device target test and check the final diff to confirm that there are no secondary or tertiary page changes.
