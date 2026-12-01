package com.hmx.assistant

import android.app.Notification
import android.app.Service
import android.os.Build
import android.content.pm.ServiceInfo

/**
 * The service enters the foreground and returns true successfully. Android [typeSince] starts with front-end service type [type](special-use types must be declared from Android 14, microphone types from Android 11);
 * Older systems did not have types. When the system does not allow entry to the foreground (background startup is denied, lack of permissions), it returns false and hands it over to [onFailure] to prevent the process from crashing.
 * The notification is created inside: if there is an error in creating the notification, it will not be considered as entering the front desk.
 */
internal inline fun Service.enterForeground(
    id: Int,
    type: Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
    typeSince: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
    onFailure: (Throwable) -> Unit = {},
    notification: () -> Notification,
): Boolean = runCatching {
    val shown = notification()
    if (Build.VERSION.SDK_INT >= typeSince) startForeground(id, shown, type) else startForeground(id, shown)
}.onFailure(onFailure).isSuccess
