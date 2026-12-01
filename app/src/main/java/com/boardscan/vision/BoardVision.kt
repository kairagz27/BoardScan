package com.boardscan.vision

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class VisionCell(
    val empty: Float,
    val white: Float,
    val black: Float,
    val piece: Char? = null,
)

enum class VisionPhase { READY, MOVING, OCCLUDED, DRIFTED, LOW_CONTRAST }

data class VisionReading(
    val cells: List<VisionCell>,
    val timestampMs: Long,
    val phase: VisionPhase,
    val calibration: BoardCalibration,
    val orientationConfident: Boolean,
)

/** Analyze serially on the camera analyzer or on the recorded-video worker. */
class BoardVision {
    private var model: ExposureModel? = null
    private var previous: Array<FloatArray>? = null
    private var observed: AppliedReading? = null
    private var alignmentFrames = 0
    private var establishedAlignment = 0f
    private var establishedObstruction = 0

    fun detect(frame: GrayFrame): BoardCalibration? = BoardDetector.detect(frame)

    /**
     * Learn the floor and available exemplars. When `standard` is true, look for the
     * initial arrangement and infer which physical corner is a1 before using those pieces.
     */
    @Synchronized
    fun calibrate(frame: GrayFrame, calibration: BoardCalibration, standard: Boolean = false): VisionReading {
        val patches = patches(frame, calibration)
        val exposure = ExposureModel.from(patches)
        val quality = gridQuality(frame, calibration)
        val features = features(patches, exposure)
        val inferred = if (standard) inferOrientation(features, exposure) else null
        val resolved = if (inferred == null) calibration else calibration.copy(quarterTurns = inferred)
        if (inferred != null) exposure.learn(features, resolved, startingPieces)
        model = exposure
        previous = patches
        establishedAlignment = quality.score
        establishedObstruction = obstruction(features)
        alignmentFrames = 0
        observed = AppliedReading(features, resolved, inferred != null)
        val phase = if (quality.strength < 10f || quality.coverage < 0.23f) VisionPhase.LOW_CONTRAST else VisionPhase.READY
        return reading(frame.timestampMs, phase, exposure, requireNotNull(observed))
    }

    /** Learn from the position corrected by the player, including custom starting positions. */
    @Synchronized
    fun confirmPosition(pieces: List<Char?>, calibration: BoardCalibration) {
        require(pieces.size == 64)
        val last = observed ?: return
        if (last.calibration.corners != calibration.corners) return
        model?.learn(last.features, calibration, pieces, confirmed = true)
    }

    @Synchronized
    fun inspect(frame: GrayFrame, calibration: BoardCalibration): VisionReading {
        val exposure = model
        val last = observed
        if (exposure == null || last?.calibration?.corners != calibration.corners) return calibrate(frame, calibration)

        val patches = patches(frame, calibration)
        val oldPatches = previous
        val globalDelta = oldPatches?.let { frameDelta(it, patches) } ?: 0f
        val changes = oldPatches?.let { previous ->
            patches.indices.count { i ->
                patches[i].indices.step(3).sumOf { j -> abs(patches[i][j] - previous[i][j] - globalDelta).toDouble() } /
                    ((PATCH_SIZE * PATCH_SIZE + 2) / 3) > 11.5
            }
        } ?: 0
        previous = patches
        val features = features(patches, exposure)
        val obscured = obstruction(features)
        val nominal = gridQuality(frame, calibration, radius = 0.14f)
        val broad = gridQuality(frame, calibration)
        val polarityChanged = broad.coverage >= 0.48f && exposure.hasReversedPolarity
        val shifted = changes < 5 && (polarityChanged || alignmentHasShifted(frame, calibration, nominal, broad))
        alignmentFrames = if (shifted) alignmentFrames + 1 else 0

        val phase = when {
            alignmentFrames >= 3 -> VisionPhase.DRIFTED
            obscured >= max(7, establishedObstruction + 5) || changes >= 10 -> VisionPhase.OCCLUDED
            changes > 0 || shifted -> VisionPhase.MOVING
            broad.strength < 9f || broad.coverage < 0.19f -> VisionPhase.LOW_CONTRAST
            else -> VisionPhase.READY
        }
        val next = AppliedReading(features, calibration, last.orientationConfident && last.calibration.quarterTurns == calibration.quarterTurns)
        observed = next
        return reading(frame.timestampMs, phase, exposure, next)
    }

    private fun alignmentHasShifted(
        frame: GrayFrame,
        calibration: BoardCalibration,
        nominal: GridQuality,
        broad: GridQuality,
    ): Boolean {
        if (nominal.score >= establishedAlignment * 0.81f || establishedAlignment < 10f) return false
        var shiftedBest = 0f
        for (offset in listOf(-0.40f, -0.25f, 0f, 0.25f, 0.40f)) {
            for (other in listOf(-0.32f, 0f, 0.32f)) {
                if (offset == 0f && other == 0f) continue
                shiftedBest = max(shiftedBest, gridQuality(frame, calibration, offset, other, 0.15f).score)
            }
        }
        return shiftedBest >= establishedAlignment * 0.58f && shiftedBest > nominal.score + max(6f, nominal.score * 0.23f) &&
            shiftedBest >= broad.score * 0.90f
    }

    private fun reading(timestampMs: Long, status: VisionPhase, model: ExposureModel, applied: AppliedReading): VisionReading {
        val cells = List(64) { index ->
            val (x, y) = physicalSquare(index, applied.calibration.quarterTurns)
            val feature = applied.features[y * 8 + x]
            model.evidence(feature)
        }
        return VisionReading(cells, timestampMs, status, applied.calibration, applied.orientationConfident)
    }

    private fun inferOrientation(features: List<SquareFeatures>, exposure: ExposureModel): Int? {
        val ranked = (0..3).map { orientation ->
            val floorA1 = physicalSquare(0, orientation).let { (x, y) -> exposure.floors[(x + y) % 2] }
            val floorH1 = physicalSquare(7, orientation).let { (x, y) -> exposure.floors[(x + y) % 2] }
            val squares = startingPieces.indices.map { index ->
                val (x, y) = physicalSquare(index, orientation)
                features[y * 8 + x]
            }
            val occupied = squares.take(16) + squares.takeLast(16)
            val empty = squares.subList(16, 48)
            val occupancySeparation = occupied.map { it.score }.median() - empty.map { it.score }.median()
            val colorSeparation = squares.take(16).map { it.tone }.median() - squares.takeLast(16).map { it.tone }.median()
            val placement = (occupancySeparation / 0.34f).coerceIn(-0.35f, 1f)
            val sidedness = (colorSeparation / 95f).coerceIn(-1f, 1f)
            val checkerboard = if (floorA1 > floorH1 + 8) -0.16f else 0.08f
            orientation to (0.50f * placement + 0.42f * sidedness + checkerboard)
        }.sortedByDescending { it.second }
        val top = ranked[0]
        return top.first.takeIf { top.second >= 0.41f && top.second - ranked[1].second >= 0.11f }
    }

    private data class AppliedReading(
        val features: List<SquareFeatures>,
        val calibration: BoardCalibration,
        val orientationConfident: Boolean,
    )

    private fun obstruction(features: List<SquareFeatures>): Int =
        features.count { it.coverage > 0.68f && it.cornerDifferences >= 2 }
}

private const val PATCH_SIZE = 12
private val startingPieces = ("RNBQKBNRPPPPPPPP" + ".".repeat(32) + "pppppppprnbqkbnr")
    .map { if (it == '.') null else it }

private fun patches(frame: GrayFrame, calibration: BoardCalibration): Array<FloatArray> =
    Array(64) { index ->
        FloatArray(PATCH_SIZE * PATCH_SIZE) { i ->
            val localX = (i % PATCH_SIZE + 0.5f) / PATCH_SIZE
            val localY = (i / PATCH_SIZE + 0.5f) / PATCH_SIZE
            val u = (index % 8 + localX) / 8
            val v = (index / 8 + localY) / 8
            frame.sample(calibration.gridPoint(u, v))
        }
    }

private fun frameDelta(previous: Array<FloatArray>, current: Array<FloatArray>): Float =
    current.indices.map { current[it][13] - previous[it][13] }.median().coerceIn(-28f, 28f)

private fun cornerLevels(patch: FloatArray): List<Float> {
    val edge = PATCH_SIZE - 3
    return listOf(1 to 1, edge to 1, 1 to edge, edge to edge).map { (x, y) ->
        (patch[y * PATCH_SIZE + x] + patch[y * PATCH_SIZE + x + 1] +
            patch[(y + 1) * PATCH_SIZE + x] + patch[(y + 1) * PATCH_SIZE + x + 1]) * 0.25f
    }
}

private fun parity(index: Int): Int = (index % 8 + index / 8) % 2

private data class SquareFeatures(
    val index: Int,
    val score: Float,
    val coverage: Float,
    val tone: Float,
    val cornerDifferences: Int,
    val shape: FloatArray,
    val parity: Int,
)

private fun features(patches: Array<FloatArray>, model: ExposureModel): List<SquareFeatures> {
    val corners = patches.map(::cornerLevels)
    val frameFloors = FloatArray(2) { tint ->
        patches.indices.filter { parity(it) == tint }.flatMap { corners[it] }.median()
    }
    model.hasReversedPolarity = (frameFloors[0] - frameFloors[1]) * (model.floors[0] - model.floors[1]) < -450f
    val exposureOffset = (frameFloors[0] + frameFloors[1] - model.floors[0] - model.floors[1]) * 0.5f
    val floorContrast = abs(model.floors[0] - model.floors[1])
    val threshold = max(12f, floorContrast * 0.12f)
    return patches.indices.map { index ->
        val patch = patches[index]
        val corner = corners[index]
        val grade = parity(index)
        val floorReference = frameFloors[grade]
        val localFloor = corner.minBy { abs(it - floorReference) }
        val localMedian = corner.median()
        val cornerAgreement = corner.count { abs(it - localMedian) < threshold }
        val base = when {
            cornerAgreement >= 3 || abs(localMedian - floorReference) < max(12f, floorContrast * 0.22f) -> localMedian
            abs(localFloor - floorReference) < max(21f, floorContrast * 0.32f) -> localFloor
            else -> floorReference
        }
        val core = ArrayList<Float>(36)
        val foreground = ArrayList<Float>(64)
        val shape = FloatArray(16)
        var foregroundStrength = 0f
        var hardCoverage = 0
        var edges = 0
        for (y in 2..9) for (x in 2..9) {
            val i = y * PATCH_SIZE + x
            val point = patch[i]
            val aboveFloor = abs(point - base)
            val membership = ((aboveFloor - threshold * 0.56f) / threshold).coerceIn(0f, 1f)
            val shapeIndex = (y - 2) / 2 * 4 + (x - 2) / 2
            shape[shapeIndex] += membership / 4
            foregroundStrength += membership
            if (aboveFloor > threshold) {
                hardCoverage++
                foreground += point
            }
            if (abs(point - patch[i + 1]) > threshold || abs(point - patch[i + PATCH_SIZE]) > threshold) edges++
            if (x in 4..7 && y in 4..7) core += point
        }
        val coreMedian = core.median()
        val tone = if (foreground.isEmpty()) coreMedian else coreMedian * 0.67f + foreground.median() * 0.33f
        SquareFeatures(
            index = index,
            score = (foregroundStrength + edges * 0.28f) / 64,
            coverage = hardCoverage / 64f,
            tone = tone - exposureOffset,
            cornerDifferences = corner.count { abs(it - floorReference) > max(25f, floorContrast * 0.24f) },
            shape = shape,
            parity = grade,
        )
    }
}

private class ExposureModel private constructor(val floors: FloatArray) {
    private var occupancyCenter = 0.155f
    private var occupancySpread = 0.036f
    private var darkTone = min(69f, floors.min() * 0.87f + 8f)
    private var lightTone = max(187f, floors.max() * 0.93f + 20f)
    private var templates = emptyList<Template>()
    private val emptySamples = arrayOfNulls<SquareFeatures>(64)
    private val occupiedSamples = arrayOfNulls<Template>(64)
    var hasReversedPolarity = false

    fun occupancy(square: SquareFeatures): Float {
        val generic = probability((square.score - occupancyCenter) / occupancySpread)
        val knownEmpty = emptySamples[square.index] ?: return generic
        val distance = featureDistance(square, knownEmpty)
        val floorAgreement = ((0.13f - distance) / 0.10f).coerceIn(0f, 1f)
        return generic * (1f - 0.93f * floorAgreement)
    }

    fun whiteShare(tone: Float): Float {
        val midpoint = (darkTone + lightTone) * 0.5f
        return probability((tone - midpoint) / max(11f, (lightTone - darkTone) * 0.14f))
    }

    fun evidence(square: SquareFeatures): VisionCell {
        val occupied = occupancy(square)
        val whiteShare = whiteShare(square.tone)
        val piece = if (occupied >= 0.73f) identify(square, white = whiteShare > 0.5f) else null
        val generic = VisionCell(1 - occupied, occupied * whiteShare, occupied * (1 - whiteShare), piece)
        val confirmed = occupiedSamples[square.index] ?: return generic
        val confidence = if (confirmed.piece.isUpperCase()) generic.white else generic.black
        if (confidence >= 0.68f) return generic
        // A stable low-contrast exemplar can prevent a standing piece from being mistaken for empty floor.
        val distance = featureDistance(square, confirmed.feature)
        val blend = ((0.08f - distance) / 0.065f).coerceIn(0f, 1f) * 0.80f
        val white = if (confirmed.piece.isUpperCase()) 0.88f else 0.04f
        val black = if (confirmed.piece.isLowerCase()) 0.88f else 0.04f
        return VisionCell(
            generic.empty * (1 - blend) + 0.08f * blend,
            generic.white * (1 - blend) + white * blend,
            generic.black * (1 - blend) + black * blend,
            piece,
        )
    }

    fun learn(features: List<SquareFeatures>, calibration: BoardCalibration, pieces: List<Char?>, confirmed: Boolean = false) {
        val mapped = pieces.indices.map { index ->
            val (x, y) = physicalSquare(index, calibration.quarterTurns)
            pieces[index] to features[y * 8 + x]
        }
        mapped.forEach { (piece, feature) -> emptySamples[feature.index] = feature.takeIf { piece == null } }
        if (confirmed) mapped.forEach { (piece, feature) ->
            occupiedSamples[feature.index] = piece?.let { Template(it, feature) }
        }
        val floorNoise = mapped.filter { it.first == null }.map { it.second.score }
        val solids = mapped.filter { it.first != null }.map { it.second.score }
        if (solids.size >= 2 && floorNoise.size >= 8) {
            val noise = floorNoise.quantile(0.78f)
            val solid = solids.quantile(0.24f)
            if (solid - noise > 0.07f) {
                occupancyCenter = (noise + (solid - noise) * 0.47f).coerceIn(0.07f, 0.38f)
                occupancySpread = ((solid - noise) * 0.18f).coerceIn(0.021f, 0.048f)
            }
        }
        val whites = mapped.filter { it.first?.isUpperCase() == true }.map { it.second.tone }
        val blacks = mapped.filter { it.first?.isLowerCase() == true }.map { it.second.tone }
        if (whites.isNotEmpty() && blacks.isNotEmpty()) {
            val white = whites.median()
            val black = blacks.median()
            if (white - black >= 32f) {
                darkTone = black
                lightTone = white
            }
        }
        val examples = mapped.mapNotNull { (piece, feature) ->
            if (piece == null || occupancy(feature) <= 0.59f || feature.coverage < 0.10f) null
            else Template(piece, feature)
        }
        if (examples.isNotEmpty()) {
            templates = (examples + templates).groupBy { it.piece }.values.flatMap { examplesOfPiece -> examplesOfPiece.take(8) }
        }
    }

    fun identify(feature: SquareFeatures, white: Boolean): Char? {
        val candidates = templates.asSequence().filter { it.piece.isUpperCase() == white }
            .map { template ->
                var distance = Float.POSITIVE_INFINITY
                for (rotation in 0..3) {
                    val angular = feature.shape.indices.sumOf { i ->
                        val dx = feature.shape[i] - template.feature.shape[rotatedIndex(i, rotation)]
                        (dx * dx).toDouble()
                    }
                    distance = min(distance, sqrt((angular / feature.shape.size).toFloat()))
                }
                template.piece to (
                    0.72f * distance + 0.28f * abs(feature.coverage - template.feature.coverage) +
                        if (feature.parity != template.feature.parity) 0.025f else 0f
                    )
            }.groupBy({ it.first }, { it.second }).map { (piece, distances) -> piece to distances.min() }
            .sortedBy { it.second }
        val first = candidates.firstOrNull() ?: return null
        val second = candidates.getOrNull(1) ?: return null
        val colorCertainty = if (white) whiteShare(feature.tone) else 1 - whiteShare(feature.tone)
        return first.first.takeIf { colorCertainty >= 0.67f && first.second < 0.23f && second.second - first.second > 0.045f }
    }

    private data class Template(val piece: Char, val feature: SquareFeatures)

    private fun featureDistance(observed: SquareFeatures, sample: SquareFeatures): Float {
        val texture = observed.shape.indices.sumOf { i ->
            abs(observed.shape[i] - sample.shape[i]).toDouble()
        }.toFloat() / observed.shape.size
        return texture + abs(observed.tone - sample.tone) / 200 + abs(observed.coverage - sample.coverage) * 0.18f
    }

    companion object {
        fun from(patches: Array<FloatArray>): ExposureModel {
            val floors = FloatArray(2) { grade ->
                patches.indices.filter { parity(it) == grade }.flatMap { cornerLevels(patches[it]) }.median()
            }
            return ExposureModel(floors)
        }
    }
}

private fun probability(value: Float): Float = (1f / (1f + exp(-value))).coerceIn(0.008f, 0.992f)

private fun List<Float>.median(): Float = quantile(0.5f)

private fun List<Float>.quantile(fraction: Float): Float {
    val sorted = sorted()
    val offset = fraction * sorted.lastIndex
    val first = offset.toInt()
    val mix = offset - first
    return sorted[first] * (1 - mix) + sorted[(first + 1).coerceAtMost(sorted.lastIndex)] * mix
}

private fun rotatedIndex(index: Int, rotation: Int): Int {
    val x = index % 4
    val y = index / 4
    return when (rotation) {
        1 -> x * 4 + 3 - y
        2 -> 15 - index
        3 -> (3 - x) * 4 + y
        else -> index
    }
}
