package com.boardscan.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.concurrent.thread

private const val NETWORK_NAME = "nn-1a298aa575a0.nnue"
private const val NETWORK_BYTES = 98_511_183L
private const val SEARCH_MILLIS = 300
private val analysisLock = Mutex()
private val movePattern = Regex("[a-h][1-8][a-h][1-8][nbrq]?")
private val uciWhitespace = Regex("\\s+")

class StockfishEngine(context: Context) {
    private val appContext = context.applicationContext

    suspend fun analyze(
        initialFen: String,
        moves: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GameAnalysis = withContext(Dispatchers.IO) {
        analysisLock.withLock {
            val executable = File(appContext.applicationInfo.nativeLibraryDir, "libstockfish.so")
            if (!executable.isFile) {
                throw IOException("Для этой архитектуры процессора в APK нет Stockfish.")
            }
            val workingDirectory = prepareNetwork()
            analyzeProcess(initialFen, moves, SEARCH_MILLIS, onProgress) {
                ProcessBuilder(executable.absolutePath)
                    .directory(workingDirectory)
                    .redirectErrorStream(true)
                    .start()
            }
        }
    }

    private fun prepareNetwork(): File {
        val directory = File(appContext.noBackupFilesDir, "stockfish")
        val network = File(directory, NETWORK_NAME)
        if (network.length() != NETWORK_BYTES) {
            if (!directory.isDirectory && !directory.mkdirs()) {
                throw IOException("Не удалось создать каталог Stockfish.")
            }
            val temporary = File.createTempFile("nnue-", ".tmp", directory)
            try {
                appContext.assets.open("stockfish/$NETWORK_NAME").use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                if (temporary.length() != NETWORK_BYTES) {
                    throw IOException("В APK повреждены данные оценки Stockfish.")
                }
                Files.move(temporary.toPath(), network.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
        }
        return directory
    }
}

internal suspend fun analyzeProcess(
    initialFen: String,
    moves: List<String>,
    searchMillis: Int,
    onProgress: (done: Int, total: Int) -> Unit,
    start: () -> Process,
): GameAnalysis {
    require('\n' !in initialFen && '\r' !in initialFen) { "FEN должна занимать одну строку." }
    val fields = initialFen.trim().split(uciWhitespace)
    require(fields.size == 6 && fields[1] in setOf("w", "b")) { "Некорректная FEN." }
    require(moves.all(movePattern::matches)) { "Некорректный ход UCI." }
    val startsWhite = fields[1] == "w"
    val points = ArrayList<AnalysisPoint>(moves.size + 1)
    UciSession(start()).use { uci ->
        uci.send("uci")
        uci.waitFor { it == "uciok" }
        uci.send("setoption name Threads value 1")
        uci.send("setoption name Hash value 32")
        uci.send("ucinewgame")
        uci.send("isready")
        uci.waitFor { it == "readyok" }

        val line = StringBuilder("position fen ").append(fields.joinToString(" "))
        onProgress(0, moves.size + 1)
        for (ply in 0..moves.size) {
            if (ply == 1) line.append(" moves")
            if (ply > 0) line.append(' ').append(moves[ply - 1])
            uci.send(line.toString())
            val whiteToMove = startsWhite == (ply % 2 == 0)
            points += uci.search(ply, whiteToMove, searchMillis)
            onProgress(ply + 1, moves.size + 1)
        }
    }
    return GameAnalysis(points, findKeyMoments(points, moves, startsWhite))
}

internal fun findKeyMoments(
    points: List<AnalysisPoint>,
    moves: List<String>,
    startsWhite: Boolean,
): List<KeyMoment> = moves.mapIndexedNotNull { index, move ->
    val before = points[index]
    val after = points[index + 1]
    val best = before.bestMove ?: return@mapIndexedNotNull null
    val whiteMoved = startsWhite == (index % 2 == 0)
    val swing = before.whiteScore.comparisonValue - after.whiteScore.comparisonValue
    val playerLoss = if (whiteMoved) swing else -swing
    KeyMoment(
        ply = index + 1,
        playedMove = move,
        recommendedMove = best,
        continuation = before.principalVariation,
        centipawnLoss = if (move == best) 0 else playerLoss.coerceAtLeast(0),
    )
}.sortedWith(
    compareByDescending<KeyMoment> { it.centipawnLoss }
        .thenByDescending { it.playedMove != it.recommendedMove }
        .thenBy { it.ply },
).let { ranked ->
    val significant = ranked.count { it.centipawnLoss >= 35 }
    ranked.take(significant.coerceIn(3, 5)).sortedBy(KeyMoment::ply)
}

internal data class SearchInfo(val depth: Int, val score: EngineScore, val pv: List<String>, val isBound: Boolean)

internal fun parseSearchInfo(line: String, whiteToMove: Boolean): SearchInfo? {
    if (!line.startsWith("info depth ")) return null
    val tokens = line.split(uciWhitespace)
    val scoreIndex = tokens.indexOf("score")
    val depth = tokens.getOrNull(2)?.toIntOrNull() ?: return null
    if (scoreIndex < 0) return null
    val value = tokens.getOrNull(scoreIndex + 2)?.toIntOrNull() ?: return null
    val whiteValue = if (whiteToMove) value else -value
    val score = when (tokens[scoreIndex + 1]) {
        "cp" -> EngineScore(centipawns = whiteValue)
        "mate" -> EngineScore(
            mateIn = whiteValue,
            mateForWhite = if (value == 0) !whiteToMove else whiteValue > 0,
        )
        else -> return null
    }
    val pvIndex = tokens.indexOf("pv")
    val pv = if (pvIndex < 0) emptyList() else tokens.drop(pvIndex + 1).takeWhile(movePattern::matches)
    val isBound = "lowerbound" in tokens || "upperbound" in tokens
    return SearchInfo(depth, score, pv, isBound)
}

private class UciSession(private val process: Process) : Closeable {
    private val writer = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val lines = Channel<String>(Channel.UNLIMITED)

    init {
        thread(isDaemon = true, name = "stockfish-uci-output") {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { reader ->
                    reader.forEach { lines.trySend(it) }
                }
                lines.close()
            } catch (error: IOException) {
                lines.close(error)
            }
        }
    }

    fun send(command: String) {
        writer.write(command)
        writer.newLine()
        writer.flush()
    }

    suspend fun waitFor(predicate: (String) -> Boolean): String = withTimeoutOrNull(20_000L) {
        var line = nextLine()
        while (!predicate(line)) line = nextLine()
        line
    } ?: throw IOException("Stockfish не ответил вовремя.")

    suspend fun search(ply: Int, whiteToMove: Boolean, millis: Int): AnalysisPoint {
        var exact: SearchInfo? = null
        var bound: SearchInfo? = null
        send("go movetime $millis")
        val bestMoveLine = waitFor { line ->
            val info = parseSearchInfo(line, whiteToMove)
            if (info != null) {
                if (info.isBound) bound = info else exact = info
            }
            line.startsWith("bestmove ")
        }
        val best = bestMoveLine.split(uciWhitespace).getOrNull(1)?.takeIf(movePattern::matches)
        val info = exact ?: bound ?: throw IOException("Stockfish не вернул оценку для полухода $ply.")
        // An interrupted deeper iteration can replace the top move without printing a new full PV.
        val pv = if (best == null) emptyList() else if (info.pv.firstOrNull() == best) info.pv else listOf(best)
        return AnalysisPoint(ply, info.score, best, pv, info.depth)
    }

    private suspend fun nextLine(): String {
        val result = lines.receiveCatching()
        val line = result.getOrNull() ?: throw IOException("Stockfish завершился без ответа.", result.exceptionOrNull())
        if (line.startsWith("info string CRITICAL ERROR") || line.startsWith("info string ERROR:")) {
            throw IOException(line.removePrefix("info string "))
        }
        return line
    }

    override fun close() {
        process.destroy()
        runCatching { writer.close() }
        lines.cancel()
    }
}
