# Compose Real device test failed during input initialization

[个人助手回复复制 #644](https://github.com/tanishka1233/HmxAI/issues/644) 的两条用例第一次运行时，都在 `Espresso.onIdle` 初始化阶段报 `NoSuchMethodException: android.hardware.input.InputManager.getInstance`。还没有点击或长按，不能将这个结果当作复制功能失败。

诊断时检查 **测试 APK** 解析出的 Espresso 版本。本次 Compose 测试间接引入的 3.5.0 在 SDK 37 真机上走了不可用的反射入口；[Espresso 3.7.0 的发布说明](https://developer.android.com/jetpack/androidx/releases/test#espresso-3.7.0)列出了对此的修复。只在 `androidTestImplementation` 指定修复版本，重建、覆盖安装测试 APK，再运行同一条用例；无需调整手机的隐藏 API 策略。

Verify once: the same SDK 37 device, the same Dev application, after covering only the test package, `PersonalReplyCopyTest` changed from two initialization failures to two passes, including clipboard assertions for long press, drag selection, full selection, and full text copy.

Applicable Boundary: The above stack occurs before the use case is executed. Another kind of failure occurs in **Clipboard readback** just after overwriting the installation: the same phone's clipboard (`ClipboardManager`) allows writing, but refuses reading because the test window has not yet gained focus, and the assertion gets null. After `PersonalReplyCopyTest` waiting for `Activity.hasWindowFocus()`, click "Overwrite Install → Start Test Now" to pass the retest. This timing issue has nothing to do with Espresso initialization; if the text has been read but the range is wrong, the reply component's selection should be checked.
