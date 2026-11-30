# Read the complete run log on the phone connected to USB

`./gradlew :app:assembleLogs` Generate local inspection package `app-logs.apk`, the display name is
**MAX Logs**, the package name is `com.hmx.assistant.logs`. It uses native debug signatures,
Installs side-by-side with the official MAX without overwriting the original app's conversations, keys, and settings.

This build turns on Android `debuggable`, so computers with USB debugging authorization can pass
`adb run-as` Reads this application's private directory; it does not change other applications' access permissions.
Verbose Trace is on by default and can be turned off in the settings of MAX. After the run is completed, the existing debug package
The logic also mirrors `run.json`, `events.jsonl` and screenshots to the external file directory `runs/`.

After installing and configuring the model and mobile assistant, execute the task once and then pull the records:

```sh
adb -s SERIAL install -r app/build/outputs/apk/logs/app-logs.apk
adb -s SERIAL shell run-as com.hmx.assistant.logs ls files/runs
python3 tools/pull-logs.py --device SERIAL --output mika-logs.tar
```

adb other than PATH can be specified with `--adb /absolute/path/to/adb`.
The archive only contains `files/runs` (summary, tool parameters and results, screenshots) and
`no_backup/harness-traces` (documented details Trace), does not export model keys or entire app data.
For consistent records, export the task after it is completed. Trace Keep existing masking, length limits, and storage quotas,
Hidden reflections of the model will not be included; requests and responses that are not recorded before running cannot be recovered afterwards.

The official version has different signatures from the local package and cannot be directly overwritten and installed. This package also cannot read old tasks in the official version's private directory.
The debug flags, Trace defaults, and package names for other build types remain as configured.
