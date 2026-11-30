# FAQ

Simplified Chinese | [English](faq.en.md)

README 里只放了最常被问到的几条，这里是完整的问答。手机操作设置中每一步的具体报错，见[设置指南的「遇到问题」](setup-guide.md#遇到问题)。

## Installation and getting started

**I just want to chat, surf the Internet, and process files. Do I also need to pair for wireless debugging? **
Need not. Paired wireless debugging is just for operating the phone App; it is just for chatting, using the built-in browser, and processing files in the sandbox. Once installed and connected to the model, it can be used, even Android 11.

**Why recommend Android 14? Can the old system be used? **
MAX When operating on a separate background screen App, you can use the mobile phone operation capabilities starting from Android 12; operating the background screen on Android 12 and 13 may affect the focus of the main screen. Starting from Android 14, the background screen has its own focus, which does not affect your typing on the home screen, so it is more recommended. Just web, sandbox, and chat, and Android 11 works too.

**Not sure if your mobile phone will work? **
设置 › 恢复与修复 › 兼容性自检，一分钟跑完，结果可以一键用[设备报告](https://github.com/tanishka1233/HmxAI/issues/new?template=device-report.yml)反馈给我们。

**APK Where do updates come from? **
Only releases from [GitHub Releases](https://github.com/tanishka1233/HmxAI/releases) in this repository. What has been changed in each version is written in the release notes of that version. You can also download and install it directly from "About › Check for Updates" in App.

## Mobile phone operation

**Wireless debugging turned off by itself? **
The original version of Android will turn off wireless debugging after Wi-Fi is disconnected and the phone is restarted. "Automatically turn on wireless debugging" in "Recovery and Repair" in settings is turned on by default: MAX will turn it on and then connect when needed (you need to allow MAX to modify system settings). The first time you go to a certain Wi-Fi, the system will ask if you want to allow it. Please open it manually and check "Always allow this network". If you still can't connect, go back to the "Set up phone operation" wizard in the settings and re-pair.

**Can't find wireless debugging in the system? **
有的手机系统去掉了这一项。可以用一台装了 adb 的电脑，经 USB 数据线启动手机助手，见[设置指南的「用电脑启动」](setup-guide.md#另一种办法用电脑启动usb-数据线)。

**Accessibility services have been turned off? **
The system sometimes stops accessibility services (for example, after the process is cleaned up). "Turn on accessibility for me" is turned on by default, and MAX will turn it back on by itself; if it cannot be fixed, the settings page will prompt you to turn it on manually.

**Some App pages cannot be read or cut? **
Screenshots are prohibited on some pages (such as payment and password input). MAX cannot see the screen and cannot recognize the words on it. This type of page needs you to take over the processing and return it to MAX after processing.

## model

**Can I use the model running on my own computer or LAN? **
可以，服务商选「自定义」，填局域网地址即可，见[模型与登录](models.md#用自己电脑或局域网里跑的模型)。

**Can API Key be used without API? **
可以用 ChatGPT（Plus / Pro）、xAI / Grok、OpenRouter 账号登录，见[模型与登录](models.md#用账号登录不用填-key)。

## Use on computer

**Can I assign tasks to MAX from the computer? **
可以，电脑上的 AI 工具通过 CLI + Skill 或 MCP 都行，通常选一种，见[从电脑使用 MAX](computer.md)。

## Language

**App What languages are available? **
The interface is available in Simplified Chinese, Traditional Chinese, English, Arabic, Persian, Japanese, Korean, Spanish, Portuguese, Russian and Indonesian, a total of 11 languages; follow the system language (English is used when the system language is not among them), or you can switch it in Settings › Language and Appearance › Language. The built-in App and website knowledge are written in Chinese, which does not affect speaking with MAX in other languages.

## Privacy

**Where is my data sent? **
没有 MAX 服务器：你的话、屏幕内容只发给你自己配置的模型服务商；API Key、记忆加密保存在手机上，对话、运行记录只存在本机。详见[免责声明与数据隐私](disclaimer.md)。
