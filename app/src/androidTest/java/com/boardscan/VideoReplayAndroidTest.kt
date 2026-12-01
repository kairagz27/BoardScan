package com.boardscan

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.boardscan.data.BoardScanDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VideoReplayAndroidTest {
    @Test
    fun recordedBoardFlowsThroughCaptureHistoryStockfishAndPgn() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        val db = Room.inMemoryDatabaseBuilder(app, BoardScanDatabase::class.java).build()
        val clip = File.createTempFile("boardscan-test-", ".mp4", app.cacheDir)
        instrumentation.context.assets.open("boardscan-synthetic-replay.mp4").use { input ->
            clip.outputStream().use { output -> input.copyTo(output) }
        }

        val model = withContext(Dispatchers.Main) { BoardScanModel(app, db.games()) }
        try {
            withContext(Dispatchers.Main) { model.newCapture(Uri.fromFile(clip)) }
            val setup = withTimeout(20_000) {
                model.state.first { it.capture.visionReady && it.capture.orientationReady }
            }
            assertNotNull(setup.capture.calibration)

            withContext(Dispatchers.Main) { model.start() }
            val review = withTimeout(90_000) { model.state.first { it.page == Page.Review } }
            assertEquals(listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6"), review.moves.map { it.uci })
            assertEquals(listOf("e4", "e5", "Nf3", "Nc6", "Bb5", "a6"), review.moves.map { it.san })
            assertTrue(review.moves.zipWithNext().all { (first, next) -> first.timestampMs < next.timestampMs })

            withContext(Dispatchers.Main) { model.finish("1/2-1/2") }
            val history = withTimeout(15_000) { model.history.first { list -> list.any { it.result == "1/2-1/2" } } }
            val saved = history.single().saved()
            assertEquals(6, saved.game.moves.size)
            assertEquals(review.position.fen, saved.game.position.fen)
            assertEquals("1/2-1/2", saved.game.result)

            withContext(Dispatchers.Main) { model.analyze() }
            val result = withTimeout(60_000) {
                model.state.first { it.analysis != null || it.analysisError != null }
            }
            assertEquals(null, result.analysisError)
            val analysis = requireNotNull(result.analysis)
            assertEquals(7, analysis.points.size)
            assertTrue(analysis.keyMoments.isNotEmpty())
            val pgn = withContext(Dispatchers.Main) { model.pgn() }
            assertTrue(requireNotNull(pgn).contains("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 1/2-1/2"))
        } finally {
            withContext(Dispatchers.Main) { model.viewModelScope.cancel() }
            db.close()
            clip.delete()
        }
        Unit
    }
}
