---
name: android-settings
display: Android settings
packages: ["com.android.settings"]
aliases: ["System Settings", "Phone Settings", "Android Settings", "Settings", "Settings"]
sites: []
open: Settings
description: Android system settings, manage network, display, permissions, account and system information
---
## what is
The settings that come with the Android system, package name `com.android.settings`.

## interface
The homepage is a list of categories with a search box at the top; after clicking into a category, there are sub-pages and detail pages layer by layer. The names, categories, and levels of setting items will vary with system versions and mobile phone manufacturers. Some manufacturers will also add their own entrances. The text and appearance of the return button change with the page. Whether to return to the home page is judged by the page title and structure.

## Function
- **Search setting items**: The search box at the top can find setting items directly by name.
- **Switch settings**: Wi-Fi, Bluetooth, airplane mode, positioning, etc. The status of a switch is sometimes only represented by color and position, and there may not necessarily be clear "on/off" text in the interface tree.
- **About mobile phones**: model, system version, etc., there may also be identifications such as serial number, IMEI, device name, etc. on the same page.
- **Permissions, Developer Options, Account, Security, System Update, Installation Source, Reset**: Modification will actually change the device status.

## Known phenomenon
Clicking the switch will switch the state immediately, so when you just want to know the current state, you have to read accessibility properties or see screenshots, and you can't rely on clicking.
