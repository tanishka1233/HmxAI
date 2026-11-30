package com.hmx.assistant.shell;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Surface;

// Resident service running in the process of shell identity (uid 2000): built-in assistant launched by wireless debugging.
interface IMikaShell {
    int createDisplay(in Surface surface, int width, int height, int dpi) = 1;
    void releaseDisplay(int displayId) = 2;
    // 0=Started 1=The user is using the App on the home screen (do not start, do not disturb the home screen) 2=There is no launchable entry 3=Error
    int startApp(int displayId, String packageName) = 3;
    int topTaskId(int displayId) = 4;
    boolean moveTask(int taskId, int displayId) = 5;
    boolean injectKey(int displayId, int keyCode) = 6;
    boolean injectTap(int displayId, int x, int y) = 7;
    boolean setAudioMuted(String packageName, boolean muted) = 8;
    // Cold start: end the process of App first and then start it; the return value is the same as startApp, if the user is using the home screen, it does not end and returns 1;
    // App will not end when there are tasks outside the screen of MAX, but will start normally and return to 4
    int restartApp(int displayId, String packageName) = 9;
    // The current PLAY_AUDIO mode of the package (allow/ignore/default…); cannot read and returns null
    String getAudioMode(String packageName) = 10;
    // Set PLAY_AUDIO back to the specified mode; used for MAX to restore by persisting records after abnormal exit
    boolean setAudioMode(String packageName, String mode) = 11;
    // The screen where the task is located; the task no longer exists and returns -1
    int displayOfTask(int taskId) = 12;
    // The package to which the top page of the task belongs; if the task does not exist, return null
    String packageOfTask(int taskId) = 13;
    // As shell, set the clipboard to this plain text (without popping up the system's "Copied" overlay) for pasting into the editing area where only real input is required.
    // Content marked sensitive (API 33+). Make a note of the original clipboard before setting it up for the first time; leave the original clipboard untouched if it cannot be read. Returns 0=already set 1=cannot read original clipboard (unchanged) 2=error
    int setClipText(String text) = 14;
    // Restore the clipboard before setClipText (clear it if it was originally empty); if it has been replaced by the user, it will not move and is considered completed. If it cannot be read at the moment, the record will be kept and return to false to be restored next time.
    boolean restoreClip() = 15;
    // Open a link or Android settings page (press VIEW when action is empty to open uri; packageName defines which App opens it.
    // The return value is the same as startApp, and 5=No App can be opened 6=The link is not allowed; the parsed App will not start when there is a task on the main screen, and return 1
    int startView(int displayId, String action, String uri, String packageName) = 17;
    // The MAX virtual screen where the task of this package is located (used for checking conflicts in parallel tasks); if it is not on any screen of MAX, -1 is returned
    int displayOfPackage(String packageName) = 18;
    // setClipText The previous text of the user's clipboard (originally empty or an empty string when it is not text); there is no return to be restored null. Provide MAX encryption to leave the base and restore after the process is killed.
    String savedClipText() = 19;
    // When MAX is still in the clipboard ours, it will be replaced with the user's original text original (empty string will be cleared); it will not move if it has been replaced by the user.
    // Has been restored, the user has been changed or restoration is no longer required and returns true; cannot read or write fails at this time and returns false, the caller retains the encryption.
    boolean restoreClipText(String original, String ours) = 20;
    // [uid, pid]; MAX of the process where the service is located. Before accepting Binder of the built-in assistant, confirm that it is in the process to be handed over.
    int[] identity() = 21;
    // Undo the changes left by MAX this time (restore clipboard, unmute, release all virtual screens), the process will not exit; use the built-in assistant to unbind
    void releaseAll() = 22;
    // Connect to MAX's own WebView debug socket as shell (the abstract name webview_devtools_remote_<pid>, pid must be the process of MAX,
    // Return the connected socket; if the name is illegal or cannot be connected, return null. MAX Use this when your direct connection is blocked by the system.
    ParcelFileDescriptor openDevtoolsSocket(String name) = 23;
    // In the context of the virtual screen that has been created in this task, execute the command as shell; return exitCode and output.
    Bundle runSystemCommand(int displayId, String command) = 24;
    // The complete class name of Activity at the top of the current virtual screen; returns null when there is no task.
    String topActivity(int displayId) = 25;
    // Send Ctrl+keys to this screen (only A to select all, V to paste): 0=Pressed but not delivered 1=The entire key has been delivered 2=Maybe only part of it has been delivered
    int injectCtrlKey(int displayId, int keyCode) = 26;
    // `pm list users` is output as is; the error is null
    String listUsers() = 27;
    // `pm list packages --user <userId>` is output as is; the error is null
    String listPackages(int userId) = 28;
    // This package comes with the system (including updated systems App); if not found, return false
    boolean isSystemPackage(String packageName) = 29;
    // Share a piece of text to the package (ACTION_SEND text/plain, EXTRA_TEXT) and launch it to this screen; the return value is the same as startApp, and 5 = the package does not receive text sharing pages;
    // This package does not start and returns 1 when there are tasks on the home screen.
    int startShare(int displayId, String packageName, String text) = 30;
    // From now on, stare at the home screen windowMs: and note down all the tasks that have been changed at the top of the home screen (see mainArrivals); if you return to the top task on the home screen at this moment, it will be -1.
    // Agent Before each action, call: App When opening another App not from its own page on the MAX screen, but from the background, the system puts it on the home screen, and MAX recognizes and moves it back accordingly
    int watchMainScreen(int windowMs) = 31;
    // sinceUptimeMs(SystemClock.uptimeMillis) After that, the topmost tasks appear on the main screen, arranged one after another; see MainScreenWatch.toBundle for fields. The error is null
    Bundle mainArrivals(long sinceUptimeMs) = 32;
    // The user to whom the task belongs (the clone or work profile is another user); if the task does not exist, -1 is returned
    int userOfTask(int taskId) = 33;
    // Press one finger on MAX your own screen for one touch: times[i] milliseconds (relative to pressing) when the finger is (xs[i], ys[i]); the first point is pressed and the last point is lifted.
    // Inject one by one according to time, and return after the injection is completed (about 10 seconds at most); if the screen is not MAX, the parameters are incorrect, or the injection is not successful when pressed, false will be returned
    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times) = 34;
    // System actions (setting alarm clocks, timers, opening alarm clock lists, opening prefilled new schedules, see SystemIntents; other intent will not be started), start to this screen.
    // First start as shell; the page to be taken over requires MAX to have permissions (such as setting an alarm clock) but shell does not, instead issue MAX. asMika (start as MAX,
    // The screen is still the same). The return value is the same as startView:5=no page to be connected, 6=not included in the list; the App that takes over does not start when there are tasks on the main screen, and returns 1
    int startSystemAction(int displayId, in Intent intent, in PendingIntent asMika) = 35;
    // Run a setup command (authorization, accessibility list, etc.; same as paired wireless debugging run) as shell, not limited to a certain screen; return exitCode and output.
    // When the assistant is installed on a computer with USB and has not been paired for wireless debugging, commands like MAX can only be accessed here.
    Bundle runCommand(String command) = 36;
    // After the process of MAX is killed, should the assistant pull it up (RestoreWish.flags:1=pull it up 2=write back to the accessibility service before pulling it up).
    // The assistant cannot read the settings of MAX and only remembers the last one submitted; MAX must be submitted after each handover and when the wish changes.
    void setRestoreWish(int flags) = 37;
    // The number of users who can open App inside (available clones, work profiles; see AppCopies for rules): users=int[] number, summary=a line for diagnostic information
    // (number, tag, type, data group, excluding name and installed content); the user who cannot be read is null
    Bundle appCopyUsers() = 38;
    // Open the package in another user userId and boot to this screen; only recognize the copies listed in appCopyUsers, and return 8 for others. The return value is the same as startApp / restartApp.
    // Home screen, MAX The occupation on another screen only looks at this copy (package name + user): the user does not block this copy when using the original copy on the home screen, and vice versa.
    // When cold, only the process in this user is ended, and the other one is left unchanged; userId is the same as startApp / restartApp when it is MAX's own user.
    int startAppInUser(int displayId, String packageName, int userId, boolean cold) = 39;
    // The package is on the MAX virtual screen where the task in the userId user is located; not on any screen in MAX returns -1
    int displayOfPackageInUser(String packageName, int userId) = 40;

    // Main screen device preparation, separate from virtual screen button whitelist; credentials are only passed in through Binder, not through shell command line.
    boolean wakeDevice() = 41;
    boolean dismissDeviceKeyguard() = 42;
    // clear=The number of existing characters to be deleted before input (the empty box is 0 to avoid turning off the password page on some systems with the empty box DEL)
    boolean enterDeviceCredential(int kind, in byte[] credential, int clear) = 43;

    // Same as getAudioMode / setAudioMuted / setAudioMode, it applies to the user's share (avatar, work information) of userId;
    // When userId is MAX's own user, it is equivalent to the original ones. PLAY_AUDIO Set up separately by package + user, the two copies do not affect each other
    String getAudioModeInUser(String packageName, int userId) = 44;
    boolean setAudioMutedInUser(String packageName, int userId, boolean muted) = 45;
    boolean setAudioModeInUser(String packageName, int userId, String mode) = 46;
    // This package (userId) has visible tasks on the home screen, that is, the user is using it on the home screen; when the home screen cannot be seen clearly, return to true
    boolean visibleOnMainScreen(String packageName, int userId) = 47;

    // End of task: Process App on this screen according to the rules (see AppsAfterTask), and then release this screen. The remaining ones are moved to the home screen and ranked at the end (not in front of the user’s eyes).
    // The current sound and the screen in close are turned off. keep / close is the key marked by the model (package name, the other is package name@user).
    // Return AppsAfterTask.KEY_*: kept=the key left, closed=the "key: reason" that is turned off, note=the reason why it cannot be moved (can be empty). Screens that are not MAX are null
    Bundle finishDisplay(int displayId, in String[] keep, in String[] close) = 48;
    // When the security lock screen is still on the notification/fingerprint page, do a universal slide-up directed to SystemUI; no credentials are included.
    boolean revealDeviceCredential() = 49;

    // Only in the virtual screen of MAX and the specified front task, input the printable ASCII as a keyboard event; do not send control characters
    // 0=Not sent 1=All events have been delivered 2=Delivery is uncertain (only the prefix may be entered)
    int injectAsciiText(int displayId, int taskId, String packageName, String text) = 50;

    // Make a directed click on SystemUI, used for the "Unlock with password" type of back button on the biometric priority lock screen; does not include credentials.
    boolean revealDeviceCredentialTap(int x, int y) = 51;

    // Call audio is independent of call controls. 0=Automatic, 1=Direct connection to operator audio, 2=Android PSTN Redirect.
    Bundle probeCallAudio(int mode) = 52;
    // Only ACTIVE operator calls; owner Each call is independent and stops on death. Anonymous pipes that are readable downstream/writable upstream are all mono channels PCM16LE.
    Bundle openCallAudio(int mode, IBinder owner) = 53;
    void stopCallAudio(IBinder owner) = 54;
    boolean flushCallAudio(IBinder owner) = 55;
    Bundle callAudioStats(IBinder owner) = 56;

    // The current user's /sdcard or /storage/emulated/<user> absolute path, sorted by name; first afterName=null,limit is 1..128.
    // status=ok/not_found/denied/not_directory/invalid/io_error; when successful names, types
    // (0=other or link 1=ordinary file 2=directory) equal length, next is passed to the next page if it is not empty; snapshots are not guaranteed when the directory changes.
    Bundle listFiles(String path, String afterName, int limit) = 57;
    // Open a normal file for reading only; result status=ok/not_found/denied/not_file/invalid/io_error,
    // On success fd is ParcelFileDescriptor and the caller is responsible for closing. The path is accessed with permissions of shell.
    Bundle openFile(String path) = 58;
    // Read-only, bounded search; returns status, paths, visited, truncated, and optionally reason.
    Bundle searchFiles(String path, String name, String extension, long modifiedAfter, long modifiedBefore, int maxDepth, int maxEntries, int timeoutMs) = 59;
    // Replace the device-file bridge policy. Empty roots deny all access; protocol and revision are separate.
    Bundle setDeviceFilePolicy(int protocol, String session, long revision, in String[] roots, in boolean[] recursive) = 60;

    // Share a file in the workspace to a package: ACTION_SEND + EXTRA_STREAM, content URI Authorized to read; only open the sharing page, not sent.
    int startShareFile(int displayId, String packageName, String uri, String mime, String text) = 61;

    // Changes the MAX virtual screen size in place and replaces the Surface of the receiving screen, preserving on-screen tasks.
    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int dpi) = 62;

    // To find the same task of App, give priority to the specified screen, then the main screen, and then other screens. Returns [taskId, displayId], empty if there is no task, null for read failure.
    @nullable int[] findTaskForPackage(String packageName, int userId, int displayId) = 63;

    // Use the previously determined destruction transaction number; AIDL requires either all methods to be numbered or none to be numbered.
    void destroy() = 16777114;
}
