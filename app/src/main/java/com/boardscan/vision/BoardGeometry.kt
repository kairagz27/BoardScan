package com.boardscan.vision

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

data class GrayFrame(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
    val timestampMs: Long,
) {
    init {
        require(width > 1 && height > 1 && pixels.size == width * height)
    }

    internal fun luma(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 255

    internal fun sample(point: Point): Float {
        val x = (point.x * (width - 1)).coerceIn(0f, (width - 1).toFloat())
        val y = (point.y * (height - 1)).coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(x).toInt().coerceAtMost(width - 2)
        val y0 = floor(y).toInt().coerceAtMost(height - 2)
        val fx = x - x0
        val fy = y - y0
        val top = luma(x0, y0) * (1 - fx) + luma(x0 + 1, y0) * fx
        val bottom = luma(x0, y0 + 1) * (1 - fx) + luma(x0 + 1, y0 + 1) * fx
        return top * (1 - fy) + bottom * fy
    }
}

data class Point(val x: Float, val y: Float) {
    internal fun distance(other: Point): Float = hypot(x - other.x, y - other.y)
}

/** Corners are physical TL, TR, BR, BL in clockwise order in the displayed image. */
data class BoardCalibration(
    val corners: List<Point>,
    val quarterTurns: Int = 0,
) {
    init {
        require(corners.size == 4 && corners.all { it.x.isFinite() && it.y.isFinite() })
        require((0..3).all { i ->
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            val c = corners[(i + 2) % 4]
            (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > 0.001f
        }) { "Select four distinct clockwise corners of a visible board." }
        require(quarterTurns in 0..3)
    }

    private val map = Perspective(corners)

    /** Map a point in the unrotated, top-left-origin physical board to the image. */
    fun gridPoint(u: Float, v: Float): Point = map.project(u, v)

    /** Map a square index (a1=0, b1=1, a2=8) to the image. */
    fun squareCenter(index: Int): Point {
        require(index in 0..63)
        val (x, y) = physicalSquare(index, quarterTurns)
        return gridPoint((x + 0.5f) / 8, (y + 0.5f) / 8)
    }

    fun withA1(point: Point): BoardCalibration {
        val closestCorner = corners.indices.minBy { corners[it].distance(point) }
        return copy(quarterTurns = when (closestCorner) {
            0 -> 1
            1 -> 2
            2 -> 3
            else -> 0
        })
    }
}

internal fun physicalSquare(index: Int, quarterTurns: Int): Pair<Int, Int> {
    val x = index % 8
    val y = 7 - index / 8
    return when (quarterTurns) {
        1 -> 7 - y to x
        2 -> 7 - x to 7 - y
        3 -> y to 7 - x
        else -> x to y
    }
}

/** Project the four corners of the unit square onto an arbitrary convex quadrilateral. */
internal class Perspective(corners: List<Point>) {
    private val x0 = corners[0].x
    private val y0 = corners[0].y
    private val x1 = corners[1].x
    private val y1 = corners[1].y
    private val x2 = corners[2].x
    private val y2 = corners[2].y
    private val x3 = corners[3].x
    private val y3 = corners[3].y
    private val dx1 = x1 - x2
    private val dy1 = y1 - y2
    private val dx2 = x3 - x2
    private val dy2 = y3 - y2
    private val dx3 = x0 - x1 + x2 - x3
    private val dy3 = y0 - y1 + y2 - y3
    private val denominator = dx1 * dy2 - dx2 * dy1
    private val g = (dx3 * dy2 - dx2 * dy3) / denominator
    private val h = (dx1 * dy3 - dx3 * dy1) / denominator
    private val a = x1 - x0 + g * x1
    private val b = x3 - x0 + h * x3
    private val d = y1 - y0 + g * y1
    private val e = y3 - y0 + h * y3

    fun project(u: Float, v: Float): Point {
        val scale = g * u + h * v + 1
        return Point((a * u + b * v + x0) / scale, (d * u + e * v + y0) / scale)
    }
}

internal data class GridQuality(val strength: Float, val coverage: Float) {
    val score: Float
        get() = strength * coverage
}

/** Score a grid from local checkerboard phase at each interior corner. */
internal fun gridQuality(
    frame: GrayFrame,
    calibration: BoardCalibration,
    xShift: Float = 0f,
    yShift: Float = 0f,
    radius: Float = 0.22f,
): GridQuality {
    var positive = 0
    var negative = 0
    var positiveTotal = 0f
    var negativeTotal = 0f
    for (y in 1..7) {
        for (x in 1..7) {
            val left = (x + xShift - radius) / 8
            val right = (x + xShift + radius) / 8
            val top = (y + yShift - radius) / 8
            val bottom = (y + yShift + radius) / 8
            val tl = frame.sample(calibration.gridPoint(left, top))
            val tr = frame.sample(calibration.gridPoint(right, top))
            val bl = frame.sample(calibration.gridPoint(left, bottom))
            val br = frame.sample(calibration.gridPoint(right, bottom))
            val parallel = ((tl + br) - (tr + bl)) * 0.5f
            val phase = if ((x + y) % 2 == 0) parallel else -parallel
            val diagonalNoise = (abs(tl - br) + abs(tr - bl)) * 0.32f
            val coherent = abs(phase) - diagonalNoise
            if (coherent >= 8f) {
                if (phase > 0) {
                    positive++
                    positiveTotal += coherent.coerceAtMost(145f)
                } else {
                    negative++
                    negativeTotal += coherent.coerceAtMost(145f)
                }
            }
        }
    }
    return if (positive >= negative) {
        GridQuality(positiveTotal / positive.coerceAtLeast(1), positive / 49f)
    } else {
        GridQuality(negativeTotal / negative.coerceAtLeast(1), negative / 49f)
    }
}
