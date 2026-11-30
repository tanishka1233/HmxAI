# sandbox script

Skills and website knowledge can be brought with scripts and placed under `scripts/` in their respective directories. After packaging, these directories appear under `/opt/mika/skills/` in the sandbox,
Run in a sandbox by `run_bundled_script`. Parameters:

- `source`: The directory where the script is located, that is, `knowledge_read`, `skill_read` and `scriptSource` given in the results, for example `skills/documents`;
- `script`: The script path in the directory, such as `scripts/extract_pdf.py`;
- `args`: Parameter array (up to 50), handed to the script as it is, without shell;
- `timeoutSec`: Time limit, 1–600 seconds, default 60.

The interpreter is selected by extension: `.py` uses python3, `.mjs`, `.js` uses node, `.sh` uses sh(`ScriptManifest.interpreterFor`).

There is currently a script in the repository:

| Script | Location | What to do | What is needed |
|---|---|---|---|
| `scripts/extract_pdf.py` | `skills/documents/` | Get words from text type PDF, you can press pages, view metadata, and write files; scanned files are not processed | Alpine Package `py3-pypdf` |

The above locations are all under `core/src/main/resources/`. Scripts all carry `--help`, exit with non-0 when an error occurs, and write a reason on the standard error.

## `scripts/manifest.json`

Each directory with scripts has a copy of `scripts/manifest.json`, which is an array, one item for each script:

```json
[
  {"file": "scripts/extract_pdf.py", "runnable": true, "needs": ["apk:py3-pypdf"]}
]
```

- `file`: The path of the script relative to the directory; items that are not relative paths within the directory will be discarded.
- `runnable`: Can it run in a sandbox? `false`'s script is only used to indicate what is missing, `run_bundled_script` will reject it.
- `reason`: Optional, the reason given when `runnable` is `false`.
- `needs`:依赖列表。`apk:<包名>` 表示需要这个 Alpine 包(必须在 `SANDBOX_PACKAGES` 里);`net` 表示要联网。
- `network`: Whether Internet connection is required. When set for `true` → "Allow scripts to connect to the Internet" in Advanced (off by default), `run_bundled_script` will refuse to run and prompt to turn it on.

The judgment of parsing and "whether it can run at this moment" is done at `core/.../knowledge/ScriptManifest.kt`; whether the scripts mentioned in the list and documents match the script files are checked by `BundledScriptsManifestTest`.

## Operating environment

The sandbox is based on Alpine 3.22,`SANDBOX_PACKAGES`(`core/.../cap/sandbox/SandboxPackages.kt`) and lists the software packages that come with APK: python3, nodejs, py3-pillow, py3-pypdf, tzdata. Among them, py3-pypdf is used by the PDF word fetching script; py3-pillow is currently not used by the built-in skill script, so the package itself is reserved for now; tzdata allows the command to process the local time according to the current time zone of the phone.
These packages are loaded with the running environment (`tools/sandbox/build-runtime.py` that comes with APK during construction (`tools/sandbox/build-runtime.py`, see `tools/sandbox/README.md`); when the package changes, the version of the running environment changes accordingly, and the phone will automatically re-unpack it when it is started.
