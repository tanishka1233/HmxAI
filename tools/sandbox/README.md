# Sandboxed Native Programs: Sources, Licenses and Source Code Release

MAX's sandbox comes with three executable files, all in `app/src/main/jniLibs/arm64-v8a/`, which are installed with APK into `nativeLibraryDir`.
MAX Only runs them as subprocesses, without linking them.

| File | What it is | Source | Version | License |
|---|---|---|---|---|
| `libproot.so` | PRoot Ontology, static link talloc | PRoot: `proot` source code package in `sources.lock`, add `patches/proot-*.patch`; talloc: `talloc` source code package in `sources.lock`, only compile `talloc.c`, unmodified | PRoot 5.4.0, talloc 2.4.3 | GPL-2.0-or-later(PRoot), LGPL-3.0-or-later(talloc) |
| `libproot_loader.so` | PRoot loader (static, `-nostdlib`) | same PRoot source package | 5.4.0 | GPL-2.0-or-later |
| `libmikarun.so` | MAX Sandbox launcher (timeout, network disconnection, clearing, pseudo terminal) | `app/src/main/cpp/mikarun/mikarun.c` | With MAX | MIT |

The full text of the license and copyright notice (`licenses/THIRD_PARTY_NOTICES.md`) are located at `licenses/` in the root directory of the repository.

## Comes with its own operating environment

The running environment (Alpine 3.22 minimum root file system + Python, Node and other software packages) is released with APK, in
`app/src/main/assets/runtime/rootfs.tar.xz`. When the phone starts MAX for the first time, it detects `files/sandbox/rootfs` in the background and is not connected to the Internet.

- `runtime/sources.lock`: The address of the minimum root file system is the same as SHA-256, as well as the repository, version, APKINDEX check value of each software package, SHA-256 of `.apk`.
- `runtime/pip-requires.lock`: wheel (name, version, file name, download address, SHA-256, license) to be baked into `site-packages`. Check one by one when building SHA-256
  Then directly unzip it without running pip, so offline and re-editing do not depend on PyPI; after changing to Python small version, press wheel your own tag to search again. This file is the same as `sources.lock`
  It is also a required input for the build. If it is missing, the build will fail. wheel is also the code sent with APK, so `license` is a required field for construction (remember wheel's own
  `METADATA` declared license): wheel with license GPL/LGPL/MPL, `runtime-sources.py` will take the same version of sdist and put it into the source package.
- `build-runtime.py`: Press `sources.lock` to download, verify and spell it into `rootfs.tar.xz`. Do not run the whole process apk:Unlock the software package according to the layout of apk,
  And use the metadata signed by the software package to write `/lib/apk/db/installed`, so the database seen by apk in the running environment is consistent.
  Each `.apk` must be checked against: SHA-256 in the lock file, its own RSA signature (the public key is taken from the pinned minimum root file system), the control section check value is consistent with APKINDEX,
  The data segment is consistent with `datahash` in signed `.PKGINFO`. Installation scripts and triggers that will be executed on the phone must be listed one by one `SCRIPTS_NOT_RUN`
  (It is also correct to pin SHA-256 according to the content and write down why it does not run), otherwise the build will fail.
  Simultaneously generate `app/src/main/java/com/hmx/assistant/cap/sandbox/BundledRuntime.kt`(version, SHA-256, size) and
  `app/src/main/assets/runtime/packages.json` (all packages, versions, licenses; the Open Source License page is generated from it).
- The product is reproducible byte by byte:

```bash
python3 tools/sandbox/build-runtime.py --resolve   # 换 Alpine 小版本或软件包后重新求依赖,改写 runtime/sources.lock
python3 tools/sandbox/build-runtime.py             # 生成 rootfs.tar.xz、BundledRuntime.kt、packages.json
python3 tools/sandbox/build-runtime.py --check     # 重新生成并与仓库里的产物比较,不一致或产物缺失退出 1
```

`WANT` in `build-runtime.py` must be consistent with `SANDBOX_PACKAGES` in core (check `BundledRuntimeTest`).

`--resolve` Find dependency closure according to branch index. When the minimum root file system is older than the index, that package is still the version of the root file system in the running environment
(A `apk` in the lock file cannot replace the package that comes with the root file system), so when a package requires its precise version `--resolve`, it will fail directly.
and indicate which minirootfs version to switch to.

The operating environment contains `tzdata`. Each time the command is started, `ProcRunner.env` writes the current IANA time zone of the phone to `TZ`,
Make the local time of the command line, Python and Node consistent with the phone, and retain daylight saving time and historical offset rules; after the phone switches time zones, the next command will be updated accordingly.

## File

- `sources.lock`:每行 `名称 版本 下载地址 SHA-256`。编译和打源码包都只用这里列出的源码包,下载后先核对 SHA-256。
- `patches/`:对上游源码的修改,文件名 `<名称>-<序号>-<说明>.patch`,按文件名顺序以 `patch -p1` 打上。补丁跟随被修改组件的许可证。
  - `proot-0001-exitkill.patch`: Add `PTRACE_O_EXITKILL` to the tracking options of PRoot. In this way, when PRoot exits (even if killed by SIGKILL), the kernel will kill all tracked processes, and the commands in the sandbox will not continue to run in the background.
  - `proot-0002-seccomp-trap-enosys.patch`: The seccomp policy installed by Android for App sends SIGSYS to new system calls (io_uring, clone3, faccessat2, epoll_pwait2, rseq, etc. PRoot At the signal stop point of SIGSYS(`si_code == SYS_SECCOMP`), change the return value to `-ENOSYS` and cancel the signal, and the program will take its own retreat; faccessat2 with only `AT_EACCESS` on arm64 is changed to faccessat(App The actual and effective identities of the process are always the same, and they are equivalent), and the permission judgment is still given by the kernel.
  - `proot-0003-arm64-new-path-syscalls.patch`:PRoot 5.4.0's arm64 call number table only reaches statx(291), and the newly added calls PRoot cannot be recognized. When the platform releases them, they go directly to the kernel with unconverted paths and are executed according to the host path (for example, musl's `faccessat(…, AT_EACCESS)`. Try first faccessat2, the wrong file is judged). Fill in these numbers and add them to the seccomp tracking list of PRoot: faccessat2, fchmodat2 convert paths the same as faccessat, fchmodat; execveat (will bypass the processing of execve), openat2(`RESOLVE_*` The rules are for the directory tree in the sandbox), io_uring_setup (path operations without system calls), new mounting interfaces (open_tree, move_mount, fspick, mount_setattr, open_tree_attr), setxattrat, etc. *xattrat, file_getattr/file_setattr are all returned `-ENOSYS`, the caller returns to the old call, and is converted normally by PRoot. At the same time, the out-of-bounds judgment when looking up the table is corrected (`index > length` is changed to `>=`).
  - `proot-0004-link2symlink-fstat-nonfile.patch`:link2symlink extension uses the `/proc` link of the descriptor as the path when fstat returns lstat; pipe, socket, etc. (`pipe:[…]`) lstat After failure, the original code continues to read the uninitialized stat structure. Depending on the residual value on the stack, sometimes the successful fstat is changed to -1(EPERM). Programs that check for standard descriptors on startup (node will directly abort) therefore fail randomly. Change to lstat if it fails, it will not be processed; the `" (deleted)"` suffix is ​​only checked after reading the link; when the link target disappears, -errno is returned instead of -1.
- `build-native.sh`: Download the source code from `sources.lock`, check SHA-256, apply patches, and use NDK 28.2.13676358 (API 30) to cross-compile the three programs.

## Recompile

```bash
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
tools/sandbox/build-native.sh           # 编译并覆盖 app/src/main/jniLibs/arm64-v8a/ 里的产物
tools/sandbox/build-native.sh --check   # 只重编并与仓库里的产物比较 SHA-256,不一致退出 1
```

Path prefix mapping will be done during compilation, and build-id will not be written, so the products produced by the same NDK are the same byte by byte. Use `--check` to confirm that the binaries in the repository indeed come from these sources.

## Release the source code package together with APK

每次发布 APK,都要把 `sources.lock` 列出的源码包、`patches/`、编译脚本和许可证打包成 `mika-<版本>-gpl-sources.tar.gz`,和 APK 放在同一个发布页。在仓库根目录运行:

```bash
set -euo pipefail   # 任何一步失败就停,不产出缺源码的包
VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
NAME=mika-$VERSION-gpl-sources
OUT=build/gpl-sources/$NAME
rm -rf "$OUT" && mkdir -p "$OUT"
while read -r name version url sum; do
  case "$name" in ''|'#'*) continue ;; esac
  curl -fsSL "$url" -o "$OUT/$name-$version.tar.gz"
  echo "$sum  $OUT/$name-$version.tar.gz" | shasum -a 256 -c -
done < tools/sandbox/sources.lock
cp -R tools/sandbox/patches tools/sandbox/sources.lock tools/sandbox/build-native.sh tools/sandbox/README.md "$OUT/"
cp licenses/GPL-2.0.txt licenses/GPL-3.0.txt licenses/LGPL-3.0.txt "$OUT/"
# 运行环境里每个 GPL/LGPL/MPL 软件包:Alpine 的构建配方(钉在软件包记录的 aports 提交)与上游源码,逐个按 SHA-512 核对;
# 烤进 site-packages 的 copyleft wheel(许可写在 runtime/pip-requires.lock)取同一版本的 sdist,按 PyPI 的 SHA-256 核对
python3 tools/sandbox/runtime-sources.py "$OUT/runtime"
cp tools/sandbox/build-runtime.py tools/sandbox/runtime-sources.py app/src/main/assets/runtime/packages.json "$OUT/runtime/"
cp -R tools/sandbox/runtime "$OUT/runtime/lock"
COPYFILE_DISABLE=1 tar -czf "build/gpl-sources/$NAME.tar.gz" -C build/gpl-sources "$NAME"
```

运行后得到 `build/gpl-sources/mika-<版本>-gpl-sources.tar.gz`。上传前用 `tar -tzf` 看一眼,确认里面有两个源码包、`patches/`,
As well as the directories of each GPL/LGPL/MPL software package under `runtime/`, the directories of each copyleft wheel and `runtime/SOURCES.txt`(gcc and other source codes are large, the whole package is about hundreds MB).
