package com.abhivanya.bossguide

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.abhivanya.bossguide.ui.AppViewModel
import com.abhivanya.bossguide.ui.BossGuideRoot
import com.abhivanya.bossguide.ui.theme.BossGuideTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent {
            BossGuideTheme {
                BossGuideRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** A shared job post, or a notification tap. */
    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
            if (text.isNotBlank() || subject.isNotBlank()) vm.sharedPost(subject, text)
            intent.action = null
        }
        intent.getStringExtra(EXTRA_OPEN)?.let {
            vm.openTarget(it)
            intent.removeExtra(EXTRA_OPEN)
        }
    }

    companion object {
        const val EXTRA_OPEN = "open"
        const val OPEN_RUNS = "runs"
        const val OPEN_ACCOUNT = "account"
        const val OPEN_UPDATE = "update"
    }
}
