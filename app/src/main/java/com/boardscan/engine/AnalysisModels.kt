package com.boardscan.engine

/** Values expressed from White's point of view. */
data class EngineScore(
    val centipawns: Int? = null,
    val mateIn: Int? = null,
    val mateForWhite: Boolean? = null,
) {
    val graphValue: Float
        get() = comparisonValue / 100f

    internal val comparisonValue: Int
        get() = centipawns?.coerceIn(-1_000, 1_000) ?: when (mateForWhite) {
            true -> 1_000
            false -> -1_000
            null -> 0
        }
}

data class AnalysisPoint(
    val ply: Int,
    val whiteScore: EngineScore,
    val bestMove: String?,
    val principalVariation: List<String>,
    val depth: Int,
)

data class KeyMoment(
    val ply: Int,
    val playedMove: String,
    val recommendedMove: String?,
    val continuation: List<String>,
    val centipawnLoss: Int,
)

data class GameAnalysis(
    val points: List<AnalysisPoint>,
    val keyMoments: List<KeyMoment>,
)
