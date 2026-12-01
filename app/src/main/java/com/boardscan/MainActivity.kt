package com.boardscan

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boardscan.ui.*
import java.io.File

class MainActivity : ComponentActivity() {
    private val model by viewModels<BoardScanModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BoardScanTheme {
                val ui by model.state.collectAsStateWithLifecycle()
                val games by model.history.collectAsStateWithLifecycle()
                var confirmBack by remember { mutableStateOf(false) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) {
                        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        model.newCapture(uri)
                    }
                }
                BackHandler(ui.page !in listOf(Page.Welcome, Page.Home)) {
                    if (ui.page == Page.Capture && ui.game != null) confirmBack = true
                    else model.home()
                }
                if (ui.page == Page.Welcome) Welcome(model::welcomeDone)
                else Box(Modifier.fillMaxSize()) {
                    Backdrop()
                    Box(Modifier.align(Alignment.TopCenter).widthIn(max = 555.dp).fillMaxSize().safeDrawingPadding()) {
                        when (ui.page) {
                            Page.Welcome -> Unit
                            Page.Home -> Home(games, { model.newCapture() }, { picker.launch(arrayOf("video/*")) },
                                model::historyPage, model::open)
                            Page.History -> History(games, model::home, model::open)
                            Page.Capture -> CaptureScreen(ui, model)
                            Page.Review -> Review(ui, model, ::sharePgn)
                        }
                    }
                }
                if (confirmBack) EndDialog({ confirmBack = false }) { result ->
                    confirmBack = false
                    model.finish(result)
                }
            }
        }
    }

    private fun sharePgn() {
        val pgn = model.pgn() ?: return
        try {
            val intent = pgnShareIntent(pgn)
            startActivity(Intent.createChooser(intent, "Поделиться PGN"))
        } catch (error: java.io.IOException) {
            Toast.makeText(this, "Не удалось подготовить файл PGN", Toast.LENGTH_LONG).show()
        } catch (error: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "Не удалось открыть меню отправки", Toast.LENGTH_LONG).show()
        }
    }

    private fun pgnShareIntent(pgn: String): Intent {
        val folder = File(cacheDir, "pgn").also { it.mkdirs() }
        val identifier = model.state.value.game?.id?.take(8) ?: "game"
        val file = File(folder, "BoardScan-$identifier.pgn").also { it.writeText(pgn) }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/x-chess-pgn"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Партия BoardScan")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
