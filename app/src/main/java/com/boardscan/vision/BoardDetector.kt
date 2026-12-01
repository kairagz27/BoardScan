package com.boardscan.vision

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal object BoardDetector {
    fun detect(frame: GrayFrame): BoardCalibration? {
        val likely = (edgeCandidates(frame) + centeredCandidates(frame))
            .map { it to gridQuality(frame, it).score }
            .sortedByDescending { it.second }
            .take(5)
            .map { (candidate, _) -> refine(frame, candidate) }
        return likely.filter { isCheckerboard(frame, it) }.maxByOrNull { fit(frame, it) }
    }

    /** Extract high-contrast connected outlines at several gradient levels. */
    private fun edgeCandidates(frame: GrayFrame): Sequence<BoardCalibration> = sequence {
        val edge = Edges(frame)
        for (cutoff in intArrayOf(52, 95, 142)) {
            for (component in edge.components(cutoff)) {
                val hull = convexHull(component)
                if (hull.size < 4) continue
                val shape = quadrilateral(hull)
                val centerX = shape.map { it.x }.average().toFloat()
                val centerY = shape.map { it.y }.average().toFloat()
                val origin = shape.indices.minBy { shape[it].x + shape[it].y }
                val ordered = List(4) { shape[(origin + it) % 4] }
                for (size in listOf(0.86f, 0.93f, 1f, 1.07f, 1.15f, 1.24f)) {
                    val scaled = ordered.map { point ->
                        Point(centerX + (point.x - centerX) * size, centerY + (point.y - centerY) * size)
                    }
                    if (scaled.any { it.x !in -0.025f..1.025f || it.y !in -0.025f..1.025f }) continue
                    val corners = scaled.map { Point(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                    if ((0..3).any { corners[it].distance(corners[(it + 1) % 4]) < 0.15f }) continue
                    runCatching { BoardCalibration(corners) }.getOrNull()?.let { yield(it) }
                }
            }
        }
    }

    private fun convexHull(outline: List<Point>): List<Point> {
        val points = outline.distinct().sortedWith(compareBy<Point> { it.x }.thenBy { it.y })
        if (points.size <= 3) return points
        fun half(points: List<Point>): MutableList<Point> {
            val hull = mutableListOf<Point>()
            for (point in points) {
                while (hull.size >= 2 && cross(hull[hull.lastIndex - 1], hull.last(), point) <= 0) {
                    hull.removeAt(hull.lastIndex)
                }
                hull += point
            }
            hull.removeAt(hull.lastIndex)
            return hull
        }
        return half(points) + half(points.asReversed())
    }

    private fun quadrilateral(hull: List<Point>): List<Point> {
        val shape = hull.toMutableList()
        while (shape.size > 4) {
            val vertex = shape.indices.minBy {
                abs(cross(shape[(it - 1 + shape.size) % shape.size], shape[it], shape[(it + 1) % shape.size]))
            }
            shape.removeAt(vertex)
        }
        return shape
    }

    private fun cross(a: Point, b: Point, c: Point): Float =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

    /** Keep the center search bounded for flat boards whose outside edge blends into the table. */
    private fun centeredCandidates(frame: GrayFrame): Sequence<BoardCalibration> = sequence {
        val minSide = minOf(frame.width, frame.height)
        for (size in listOf(0.44f, 0.52f, 0.6f, 0.68f, 0.76f, 0.84f, 0.92f, 0.99f)) {
            val width = minSide * size / frame.width
            for (ratio in listOf(0.72f, 0.88f, 1f, 1.14f, 1.3f)) {
                val height = minSide * size * ratio / frame.height
                for (cx in listOf(0.39f, 0.5f, 0.61f)) for (cy in listOf(0.39f, 0.5f, 0.61f)) {
                    val left = cx - width / 2
                    val top = cy - height / 2
                    val right = cx + width / 2
                    val bottom = cy + height / 2
                    if (left < 0 || right > 1 || top < 0 || bottom > 1) continue
                    yield(BoardCalibration(listOf(Point(left, top), Point(right, top), Point(right, bottom), Point(left, bottom))))
                }
            }
        }
    }

    private fun fit(frame: GrayFrame, calibration: BoardCalibration): Float =
        gridQuality(frame, calibration).score * 0.55f +
            gridQuality(frame, calibration, radius = 0.10f).score * 0.45f

    private fun refine(frame: GrayFrame, calibration: BoardCalibration): BoardCalibration {
        var current = calibration
        var score = fit(frame, calibration)
        val offsets = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
        for (step in listOf(0.026f, 0.012f, 0.006f, 0.003f)) {
            for (index in 0..3) {
                val source = current.corners
                for ((dx, dy) in offsets) {
                    val adjusted = Point(source[index].x + dx * step, source[index].y + dy * step)
                    if (adjusted.x !in 0f..1f || adjusted.y !in 0f..1f) continue
                    val candidate = runCatching {
                        current.copy(corners = current.corners.toMutableList().apply { this[index] = adjusted })
                    }.getOrNull() ?: continue
                    val quality = fit(frame, candidate)
                    if (quality > score) {
                        current = candidate
                        score = quality
                    }
                }
            }
        }
        return current
    }

    private fun isCheckerboard(frame: GrayFrame, calibration: BoardCalibration): Boolean {
        val quality = gridQuality(frame, calibration)
        return quality.coverage >= 0.55f && quality.strength >= 15f
    }

    private class Edges(frame: GrayFrame) {
        private val scale = minOf(1f, 308f / max(frame.width, frame.height))
        private val width = (frame.width * scale).roundToInt().coerceAtLeast(3)
        private val height = (frame.height * scale).roundToInt().coerceAtLeast(3)
        private val gradients = IntArray(width * height)

        init {
            val image = IntArray(width * height) { index ->
                val x = index % width * (frame.width - 1) / (width - 1)
                val y = index / width * (frame.height - 1) / (height - 1)
                frame.luma(x, y)
            }
            for (y in 1 until height - 1) for (x in 1 until width - 1) {
                val i = y * width + x
                val a = image[i - width - 1]
                val b = image[i - width]
                val c = image[i - width + 1]
                val d = image[i - 1]
                val e = image[i + 1]
                val f = image[i + width - 1]
                val g = image[i + width]
                val h = image[i + width + 1]
                gradients[i] = (abs(c + 2 * e + h - a - 2 * d - f) + abs(f + 2 * g + h - a - 2 * b - c)) / 3
            }
        }

        fun components(cutoff: Int): List<List<Point>> {
            val active = BooleanArray(gradients.size) { gradients[it] >= cutoff }
            val buffer = IntArray(gradients.size)
            val results = mutableListOf<Pair<Int, List<Point>>>()
            for (start in active.indices) {
                if (!active[start]) continue
                val minX = IntArray(height) { width }
                val maxX = IntArray(height) { -1 }
                var minY = height
                var maxY = -1
                var left = width
                var right = -1
                var first = 0
                var last = 1
                buffer[0] = start
                active[start] = false
                while (first < last) {
                    val i = buffer[first++]
                    val x = i % width
                    val y = i / width
                    minX[y] = minOf(minX[y], x)
                    maxX[y] = maxOf(maxX[y], x)
                    minY = minOf(minY, y)
                    maxY = maxOf(maxY, y)
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    for (dy in -1..1) for (dx in -1..1) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until width || ny !in 0 until height) continue
                        val next = ny * width + nx
                        if (active[next]) {
                            buffer[last++] = next
                            active[next] = false
                        }
                    }
                }
                val extent = (right - left) * (maxY - minY)
                if (last < 65 || extent < width * height * 0.045f) continue
                val outline = buildList {
                    for (y in minY..maxY) {
                        if (maxX[y] < 0) continue
                        add(Point(minX[y] / (width - 1f), y / (height - 1f)))
                        add(Point(maxX[y] / (width - 1f), y / (height - 1f)))
                    }
                }
                results += extent to outline
            }
            return results.sortedByDescending { it.first }.take(6).map { it.second }
        }
    }
}
