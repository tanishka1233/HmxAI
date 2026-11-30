package com.hmx.assistant.ui.terminal

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.animationsOff
import com.hmx.assistant.ui.theme.appearanceDark
import com.hmx.assistant.ui.theme.systemBarsFor

/**
 * User terminal: an independent page, which contains shell of this conversation workspace. Without going through the model, no running records are written;
 * Leaving the page will not end the session (turning the screen, pressing Home and then coming back will still be there). When the process is killed, it will end with App.
 */
class TerminalActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION)
        val workspaceKey = intent.getStringExtra(EXTRA_WORKSPACE)?.let(WorkspaceKey::parse)
        if (conversationId == null && workspaceKey == null) { finish(); return }
        val title = intent.getStringExtra(EXTRA_TITLE)
        val app = applicationContext as MaxApp
        setContent {
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MaxTheme(dark = dark, reduceMotion = animationsOff(this)) {
                TerminalRoute(app, conversationId, workspaceKey, title, onDone = ::finish)
            }
        }
    }

    companion object {
        const val EXTRA_CONVERSATION = "conversationId"
        const val EXTRA_WORKSPACE = "workspaceKey"
        const val EXTRA_TITLE = "title"
    }
}

/** Open the terminal from the dialog menu or the workspace line in settings. */
object TerminalLauncher {
    fun open(context: Context, conversationId: String, title: String?) {
        val intent = Intent(context, TerminalActivity::class.java)
            .putExtra(TerminalActivity.EXTRA_CONVERSATION, conversationId)
            .putExtra(TerminalActivity.EXTRA_TITLE, title)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openWorkspace(context: Context, workspace: WorkspaceKey, title: String?) {
        val intent = Intent(context, TerminalActivity::class.java)
            .putExtra(TerminalActivity.EXTRA_WORKSPACE, workspace.wire)
            .putExtra(TerminalActivity.EXTRA_TITLE, title)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
