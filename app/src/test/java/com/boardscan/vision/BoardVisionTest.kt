package com.boardscan.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class BoardVisionTest {
    private val corners = listOf(Point(0.17f, 0.15f), Point(0.83f, 0.15f), Point(0.83f, 0.85f), Point(0.17f, 0.85f))
    private val calibration = BoardCalibration(corners)
    private val initial = ("RNBQKBNRPPPPPPPP" + ".".repeat(32) + "pppppppprnbqkbnr")
        .map { if (it == '.') null else it }
    private val paleBoard = Palette(182, 83, 232, 43)
    private val walnutBoard = Palette(194, 111, 239, 25)

    @Test
    fun recoversBoardCornersAndDoesNotAcceptFlatImage() {
        val vision = BoardVision()
        assertNull(vision.detect(GrayFrame(180, 180, ByteArray(180 * 180) { 93 }, 0)))
        val actual = vision.detect(fixture(initial, paleBoard))
        assertNotNull(actual)
        val margin = 0.026f
        for (index in corners.indices) assertTrue("corner ${actual?.corners}", actual!!.corners[index].distance(corners[index]) < margin)
    }

    @Test
    fun resolvesStandardOrientationAndCellEvidenceOnTwoSyntheticSets() {
        for (palette in listOf(paleBoard, walnutBoard)) for (rotation in 0..3) {
            val vision = BoardVision()
            val frame = fixture(initial, palette, turns = rotation)
            val reading = vision.calibrate(frame, calibration, standard = true)
            assertTrue("rotation $rotation, palette $palette", reading.orientationConfident)
            assertEquals(rotation, reading.calibration.quarterTurns)
            assertEquals(VisionPhase.READY, reading.phase)
            reading.cells.forEachIndexed { i, cell ->
                val confidence = when (initial[i]?.isUpperCase()) {
                    null -> cell.empty
                    true -> cell.white
                    false -> cell.black
                }
                assertTrue("cell $i confidence $confidence", confidence > 0.67f)
                assertEquals(1f, cell.empty + cell.white + cell.black, 0.001f)
            }
        }
    }

    @Test
    fun deskCameraFrameNeverTreatsBroadHandMotionAsReady() {
        val vision = BoardVision()
        val start = fixture(initial, paleBoard)
        vision.calibrate(start, calibration, standard = true)
        val e2 = 12
        val e4 = 28
        val moved = initial.toMutableList().apply { this[e4] = this[e2]; this[e2] = null }
        assertEquals(VisionPhase.OCCLUDED, vision.inspect(fixture(moved, paleBoard, hand = true, time = 250), calibration).phase)
        val clear = fixture(moved, paleBoard, time = 500)
        assertTrue(vision.inspect(clear, calibration).phase != VisionPhase.READY)
        val settled = vision.inspect(clear.copy(timestampMs = 750), calibration)
        assertEquals(VisionPhase.READY, settled.phase)
        assertEquals(750L, settled.timestampMs)
        assertTrue(settled.cells[e2].empty > 0.83f)
        assertTrue(settled.cells[e4].white > 0.80f)
    }

    @Test
    fun warnsAfterRepeatedGeometricDriftAndAcceptsRecalibration() {
        val vision = BoardVision()
        vision.calibrate(fixture(initial, paleBoard), calibration, standard = true)
        val shifted = fixture(initial, paleBoard, shift = 0.032f)
        val phases = List(5) { vision.inspect(shifted.copy(timestampMs = (it + 1) * 250L), calibration).phase }
        assertEquals(phases.toString(), VisionPhase.DRIFTED, phases.last())
        val corrected = BoardCalibration(corners.map { Point(it.x + 0.032f, it.y) })
        val repaired = vision.calibrate(shifted, corrected, standard = true)
        assertEquals(VisionPhase.READY, repaired.phase)
        assertTrue(repaired.orientationConfident)
    }

    @Test
    fun calibratesCustomPositionAndLearnsTheCorrectedPieceSet() {
        val pieces = MutableList<Char?>(64) { null }.apply {
            this[3] = 'K'
            this[4] = 'Q'
            this[35] = 'P'
            this[56] = 'k'
            this[57] = 'n'
        }
        val vision = BoardVision()
        val original = fixture(pieces, walnutBoard)
        val custom = vision.calibrate(original, calibration)
        assertEquals(VisionPhase.READY, custom.phase)
        assertTrue(custom.cells[35].white > 0.79f)
        assertTrue(custom.cells[57].black > 0.80f)
        assertTrue(custom.cells[10].empty > 0.86f)
        assertNull(custom.cells[35].piece)
        vision.confirmPosition(pieces, calibration)
        val labeled = vision.inspect(original, calibration)
        assertEquals('P', labeled.cells[35].piece)
        assertEquals('Q', labeled.cells[4].piece)
    }

    @Test
    fun projectsTrapezoidAndMapsUserSelectedA1() {
        val points = listOf(Point(0.31f, 0.17f), Point(0.72f, 0.20f), Point(0.88f, 0.87f), Point(0.11f, 0.89f))
        val original = BoardCalibration(points)
        listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f).forEachIndexed { index, (x, y) ->
            assertTrue(original.gridPoint(x, y).distance(points[index]) < 0.00001f)
            val turned = original.withA1(points[index])
            assertEquals(index, turned.corners.indices.minBy { turned.squareCenter(0).distance(turned.corners[it]) })
        }
        val center = original.gridPoint(0.5f, 0.5f)
        assertTrue("center $center", center.y < 0.5f && abs(center.x - 0.5f) < 0.05f)
    }

    private data class Palette(val bright: Int, val dark: Int, val white: Int, val black: Int)

    private fun fixture(
        pieces: List<Char?>,
        palette: Palette,
        turns: Int = 0,
        hand: Boolean = false,
        time: Long = 0,
        shift: Float = 0f,
    ): GrayFrame {
        val width = 240
        val height = 240
        val board = CharArray(64)
        pieces.forEachIndexed { i, char ->
            val (x, y) = physicalSquare(i, turns)
            board[y * 8 + x] = char ?: '.'
        }
        val topLeftBright = turns % 2 == 0
        return GrayFrame(width, height, ByteArray(width * height) { pixel ->
            val screenX = pixel % width / (width - 1f)
            val screenY = pixel / width / (height - 1f)
            val u = (screenX - corners[0].x - shift) / (corners[1].x - corners[0].x) * 8
            val v = (screenY - corners[0].y) / (corners[3].y - corners[0].y) * 8
            if (u < 0f || v < 0f || u >= 8f || v >= 8f) return@ByteArray 126.toByte()
            if (hand && u in 1.1f..6.8f && v in 2.5f..5.1f) return@ByteArray 158.toByte()
            val squareX = u.toInt()
            val squareY = v.toInt()
            val x = u - squareX - 0.5f
            val y = v - squareY - 0.5f
            val piece = board[squareY * 8 + squareX]
            val radius = when (piece.lowercaseChar()) {
                'p' -> 0.21f
                'n' -> 0.24f
                'b' -> 0.25f
                'r' -> 0.27f
                'q' -> 0.32f
                'k' -> 0.36f
                else -> 0f
            }
            val onPiece = radius > 0 && hypot(x, y * if (piece.lowercaseChar() == 'n') 0.7f else 1f) <= radius
            val tone = if (onPiece) {
                if (piece.isUpperCase()) palette.white else palette.black
            } else {
                val sameTint = (squareX + squareY) % 2 == 0
                if (sameTint == topLeftBright) palette.bright else palette.dark
            }
            (tone + (pixel % 5) - 2).toByte()
        }, time)
    }
}
