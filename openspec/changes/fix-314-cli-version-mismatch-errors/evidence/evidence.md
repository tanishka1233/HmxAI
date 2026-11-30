# fix-314 Evidence collection

## 2026-11-18 End-to-end actual test (simulating old mobile phone HTTP service)

Simulating `GET /api/v1` returns `server_version=0.1.33`, `capabilities=["tasks","task_steer"]`:

```
$ mika … --json task run --goal test --request-id 00000000-0000-4000-8000-000000000001
{"error":{"code":"incompatible_api","message":"The MAX app on the phone (version 0.1.33) does not advertise 'task_recovery'. Rerun without --request-id to submit anyway, or update MAX on the phone to keep requests recoverable.","capability":"task_recovery","server_version":"0.1.33"}}
exit=2

$ mika … --json task export t1
{"error":{"code":"incompatible_api","message":"The MAX app on the phone (version 0.1.33) does not advertise 'run_export'. Update MAX on the phone to export runs.","capability":"run_export","server_version":"0.1.33"}}
exit=2
```

Comparing with the old copy (only one sentence):
- Old:`"Update the phone app to submit a recoverable request."`
- Old:`"This MAX APK does not support run export."`

## Single test

`python3 -m unittest discover -s companions/mika/tests`: 89 full passes (including 2 new use cases and 3 enhanced assertions).
