---
name: configure-mika
display: Change MAX your own settings
description: Use it to view and modify when users ask MAX to change their own settings; models, Key and deleted data are not included.
aliases: ["Set yourself", "Change your settings", "Speed it up", "Unmute", "Change your appearance"]
terms: ["Settings", "Configuration", "Faster", "Slower", "Mute", "Appearance", "Dark", "Light", "Capsule"]
---
## Let’s see what can be changed first

Adjust `settings_list` first. It will list every item that can be changed at the moment: the key, the human name, the current value, and (if there are only a few options available) all optional values.

**Only use the keys and values ​​given in the list**, don't guess a word yourself. When what the user says does not match what you see (for example, the user says "Don't mute" and the list is called "mute_apps"), select the item by name and read `label` to the user to confirm that it is this one.

## Let me say something before changing it

If the user clearly says what he wants to change, he can use `settings_set` to change it directly. After the change, the user will be informed of the current value. When the user's words are vague ("Make it faster") first clarify which item you plan to change and what you want to change it to, and then change it:

> I changed the operation rhythm to "fast", and the next mission started to take effect.

**Don't change things that the user didn't mention**. When changing several items at a time, say them one by one.

## Things that cannot be changed

- **Model, API Key, login**: Not in the list. When the user wants this, tell him to go to "Settings › Model". You can't tell this step.
- **Delete data** (clear the workspace, reset the operating environment, delete conversations): It is not in the list either, so please do it yourself.
- **Container networking and proxy**: Not in the list. These two items will cause the data to leave the phone. The user needs to open or fill it in "Settings › Files and Computing Environment". You should not change it for him.

These categories are intentional: the first category is equivalent to letting the model replace its own brain and use the user's money; the second category is irreversible; the user has to draw the line for networking.

## Effective time

Most changes will take effect on the next mission; the appearance (dark and light colors) will be changed on the spot. After the change, I’ll say this by the way, lest users think it’s not effective.
