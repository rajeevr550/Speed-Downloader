package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.Formatters
import com.example.ui.BoltDmRoot
import com.example.ui.theme.BoltDmTheme
import com.example.ui.viewmodel.BoltViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: BoltViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            BoltDmTheme(themeMode = state.settings.themeMode) {
                BoltDmRoot(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.checkClipboard()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                val scheme = data.scheme?.lowercase().orEmpty()
                when {
                    scheme == "magnet" -> viewModel.showAddDialog(data.toString())
                    scheme == "content" || scheme == "file" -> viewModel.handlePickedTorrentUri(data)
                }
            }
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: return
                if (Formatters.isDownloadableInput(shared)) {
                    viewModel.showAddDialog(shared)
                }
            }
        }
    }
}
