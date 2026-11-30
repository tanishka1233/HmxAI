## ADDED Requirements

### Requirement: The small window sound button can be switched in both directions

The sound button MUST after the small window is expanded is responsible for both the "restore sound" and "re-quiet" directions: the sound of the target App has been restored by the user, press it to mute it again (the task mute ledger will be used, and the ending will be restored as usual); otherwise, press to restore the sound (maintain the status quo behavior). The icon and text of the button MUST follow the real status: "Mute" has been restored and "Restore Sound" has not been restored.

#### Scenario: Press again after recovery to go back silently
- **WHEN** The target of automatic mute task App was restored by the user from the small window, and the user pressed the sound button again
- **THEN** The App is muted again and the button returns to "Restore Sound"

#### Scenario: The ending is still restored after quieting again
- **WHEN** The user mutes the restored sound, and the task ends normally.
- **THEN** The unified restoration at the end restores the sound of App to the original mode before the mission started.

#### Scenario: If re-quieting fails, try again.
- **WHEN** Press "Mute" but the mute operation fails (such as shell is temporarily unavailable)
- **THEN** The button remains in the "mute" state. Press it again to try again. The recovery process at the end of the task will not be affected.

#### Scenario: The takeover path can also be switched
- **WHEN** The task is in the takeover state of "has been handed over to the user". The user restores the sound from the small window and presses it again.
- **THEN** The taken over App is also silenced, and the button status is consistent with the virtual screen path

#### Scenario: Status is displayed truthfully
- **WHEN** The sound of the current target App of the small window has not been restored by the user (including never muted, automatically muted)
- **THEN** The button displays "Restore Sound", which is the same as before the change; click Restore and the button flips to "Mute"
