# Disclaimer and Data Privacy

Simplified Chinese | [English](disclaimer.en.md)

## Beta Description

- This is an early public beta version. Functions and interfaces are still changing rapidly, and there may be incompatible changes when upgrading.
- 目前主要在一台安卓 14 手机上测试过。别的安卓版本、别的手机上可能遇到没见过的问题，欢迎[反馈](../.github/CONTRIBUTING.zh-CN.md#报告问题)。
- MAX operates third-party App and websites on your behalf, please read the disclaimer below first.

## Disclaimer

- Using automated methods to operate third-party App and websites may violate their user agreements and run the risk of having their functions restricted and your account banned. Please use your own judgment and risk.
- 你同意的动作（以及自主模式下 MAX 替你做的动作）由你负责。重要的事请用询问模式，并检查结果（见[询问与自主](modes.md)）。
- This is Beta software and is provided "as is" without warranty of any kind (see [LICENSE](../LICENSE) for details).

## Data and privacy

- **There is no server for MAX. ** Your words, screen content, and screenshots will only be sent to the model service provider you configured yourself.
- API Key, memories and user portraits are encrypted with Android keystore and stored on the phone. Conversations, running records, and Token usage are only stored on this machine.
- Checking for updates only accesses GitHub.
- The built-in browser accesses the website you let it go to; the sandbox is connected to the Internet by default and can be turned off in the settings if it is not needed.

## Licenses and Third-Party Components

MAX Published as [Apache License 2.0](../LICENSE), copyright notice found at [NOTICE](../NOTICE).

Third-party components retain their own licenses, see [THIRD_PARTY_NOTICES.md](../licenses/THIRD_PARTY_NOTICES.md). Among them: APK contains PRoot (GPL-2.0-or-later, static link talloc, LGPL-3.0-or-later) compiled independent executable programs `libproot.so`, `libproot_loader.so`, MAX only run them as child processes; the source code address and check value are in [`tools/sandbox/sources.lock`](../tools/sandbox/sources.lock), the patch is in `tools/sandbox/patches/`, and can be recompiled with `tools/sandbox/build-native.sh`. The running environment of the sandbox (the minimum root file system and software package of Alpine Linux 3.22) is released with APK, and the corresponding source code package is attached when released. For the method, see [`tools/sandbox/README.md`](../tools/sandbox/README.md).
