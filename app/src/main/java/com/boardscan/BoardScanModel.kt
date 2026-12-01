package com.boardscan

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.boardscan.chess.*
import com.boardscan.data.*
import com.boardscan.engine.GameAnalysis
import com.boardscan.engine.StockfishEngine
import com.boardscan.vision.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

internal enum class Page { Welcome, Home, History, Capture, Review }
internal enum class CaptureStage { Setup, Live, Realign }
internal enum class BoardInput { Auto, Corners, A1 }

internal data class CaptureState(
    val stage: CaptureStage = CaptureStage.Setup,
    val standard: Boolean = true,
    val cells: List<Char> = ChessPosition.parse(START_FEN).cells,
    val white: Boolean = true,
    val castle: String = "",
    val enPassant: String = "",
    val mode: BoardInput = BoardInput.Auto,
    val manualCorners: List<Point> = emptyList(),
    val calibration: BoardCalibration? = null,
    val orientationReady: Boolean = false,
    val orientationManual: Boolean = false,
    val visionReady: Boolean = false,
    val frameRatio: Float = 4f / 3,
    val video: Uri? = null,
    val videoPreview: Bitmap? = null,
    val record: Boolean = false,
    val recordingFile: File? = null,
    val status: String = "Поместите всю доску в кадр",
    val error: String? = null,
    val revision: Int = 0,
    val positionEdited: Boolean = false,
    val detectedColors: Map<Int, Boolean> = emptyMap(),
)

internal data class ModelState(
    val page: Page,
    val capture: CaptureState = CaptureState(),
    val game: GameEntity? = null,
    val moves: List<GameMove> = emptyList(),
    val position: ChessPosition = ChessPosition.parse(START_FEN),
    val disputes: List<Dispute> = emptyList(),
    val analysis: GameAnalysis? = null,
    val analysisProgress: Pair<Int, Int>? = null,
    val analysisError: String? = null,
    val latencyMs: Long? = null,
    val stableFrameClock: Long? = null,
    val notice: String? = null,
)

internal class BoardScanModel(private val app: Application, private val dao: GameDao) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, BoardScanDatabase.obtain(app).games())

    private val prefs = app.getSharedPreferences("boardscan", 0)
    private val _state = MutableStateFlow(ModelState(if (prefs.getBoolean("welcomed", false)) Page.Home else Page.Welcome))
    val state = _state.asStateFlow()
    val history = dao.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val saveQueue = Channel<GameEntity>(Channel.UNLIMITED)
    private val cameraFrames = Channel<GrayFrame>(Channel.CONFLATED)
    private val frameLock = Mutex()
    private var active: SavedGame? = null
    private var vision = BoardVision()
    private var recognizer = MoveRecognizer()
    private var workerRevision = -1
    private var detectionTime = Long.MIN_VALUE
    private var preparedSession: String? = null
    private var videoJob: Job? = null
    private var engineJob: Job? = null
    private var liveSince = 0L
    private var recordingSince: Long? = null
    private var lastDisputeAt = Long.MIN_VALUE

    init {
        viewModelScope.launch {
            for (entity in saveQueue) {
                try { dao.save(entity) }
                catch (failure: Exception) {
                    _state.update { it.copy(notice = "Не удалось сохранить партию") }
                    Log.e("BoardScan", "Room save failed", failure)
                }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            for (frame in cameraFrames) process(frame, imported = false)
        }
    }

    fun welcomeDone() {
        prefs.edit().putBoolean("welcomed", true).apply()
        _state.update { it.copy(page = Page.Home) }
    }

    fun home() {
        videoJob?.cancel()
        engineJob?.cancel()
        _state.update { it.copy(page = Page.Home, analysisProgress = null, notice = null) }
    }

    fun historyPage() { _state.update { it.copy(page = Page.History) } }

    fun newCapture(video: Uri? = null) {
        engineJob?.cancel()
        videoJob?.cancel()
        active = null
        recordingSince = null
        val revision = _state.value.capture.revision + 1
        val setup = CaptureState(video = video, revision = revision)
        _state.value = ModelState(Page.Capture, setup)
        if (video != null) {
            videoJob = viewModelScope.launch {
                try {
                    VideoFrames.read(app, video, 200) { frame -> process(frame, imported = true); false }
                } catch (c: CancellationException) { throw c }
                catch (e: Exception) { captureError("Не удалось открыть видео") }
            }
        }
    }

    fun submit(frame: GrayFrame) {
        val received = SystemClock.elapsedRealtime()
        val timestamp = frame.timestampMs.takeIf { received - it in 0..1_500 } ?: received
        cameraFrames.trySend(frame.copy(timestampMs = timestamp))
    }

    fun positionDisplayed(firstStable: Long) {
        val latency = SystemClock.elapsedRealtime() - firstStable
        if (latency !in 0..5_000) return
        _state.update { current ->
            if (current.stableFrameClock != firstStable) current
            else current.copy(latencyMs = latency, stableFrameClock = null)
        }
        Log.i("BoardScan", "Stable eligible camera frame to displayed position: ${latency} ms")
    }

    fun input(mode: BoardInput) {
        _state.update { ui ->
            val s = ui.capture
            ui.copy(capture = s.copy(mode = mode,
                manualCorners = if (mode == BoardInput.Corners) emptyList() else s.manualCorners,
                calibration = if (mode == BoardInput.Corners || mode == BoardInput.Auto) null else s.calibration,
                orientationReady = if (mode == BoardInput.A1) s.orientationReady else false,
                orientationManual = if (mode == BoardInput.A1) s.orientationManual else false,
                visionReady = if (mode == BoardInput.A1) s.visionReady else false,
                revision = if (mode == BoardInput.A1) s.revision else s.revision + 1,
                error = null,
                status = when (mode) {
                    BoardInput.Auto -> "Ищем границы доски"
                    BoardInput.Corners -> "Отметьте верхний левый угол"
                    BoardInput.A1 -> "Коснитесь угла клетки a1"
                }))
        }
        refreshVideoSetup()
    }

    fun cameraTap(point: Point) {
        val ui = _state.value
        val s = ui.capture
        val newSetup = when (s.mode) {
            BoardInput.Auto -> return
            BoardInput.A1 -> {
                val board = s.calibration ?: return
                s.copy(calibration = board.withA1(point), mode = BoardInput.Auto,
                    orientationManual = true, orientationReady = true, revision = s.revision + 1, error = null)
            }
            BoardInput.Corners -> {
                val points = s.manualCorners + point
                val steps = listOf("Отметьте верхний правый угол", "Отметьте нижний правый угол", "Отметьте нижний левый угол")
                if (points.size < 4) s.copy(manualCorners = points, status = steps[points.lastIndex])
                else try {
                    val board = BoardCalibration(points)
                    require(board.corners.indices.all { i ->
                        val a = points[i]
                        val b = points[(i + 1) % 4]
                        val c = points[(i + 2) % 4]
                        (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x) > .002f
                    })
                    s.copy(calibration = board, manualCorners = emptyList(), mode = BoardInput.Auto,
                        status = "Проверяем разметку", revision = s.revision + 1)
                } catch (bad: IllegalArgumentException) {
                    s.copy(manualCorners = emptyList(),
                        status = "Отметьте верхний левый угол",
                        error = "Укажите четыре угла по часовой стрелке, начиная сверху слева.")
                }
            }
        }
        _state.update { it.copy(capture = newSetup) }
        if (newSetup.calibration != s.calibration) refreshVideoSetup()
    }

    fun rotate() {
        edit { s ->
            val current = s.calibration ?: return@edit s
            s.copy(calibration = current.copy(quarterTurns = (current.quarterTurns + 1) % 4),
                orientationManual = true, orientationReady = true, revision = s.revision + 1)
        }
        refreshVideoSetup()
    }

    fun standard(value: Boolean) {
        edit { it.copy(standard = value, cells = if (value) ChessPosition.parse(START_FEN).cells else List(64) { '.' },
            positionEdited = false, detectedColors = emptyMap(), orientationReady = it.orientationManual, revision = it.revision + 1) }
        refreshVideoSetup()
    }

    fun piece(index: Int, value: Char) = edit { s ->
        s.copy(cells = s.cells.toMutableList().also { it[index] = value }, positionEdited = true)
    }
    fun side(white: Boolean) = edit { it.copy(white = white) }
    fun castle(right: Char) = edit { s ->
        s.copy(castle = if (right in s.castle) s.castle.replace(right.toString(), "") else s.castle + right)
    }
    fun enPassant(square: String) = edit { it.copy(enPassant = square.take(2).lowercase()) }
    fun record(enabled: Boolean) = edit { it.copy(record = enabled) }

    fun start() {
        val ui = _state.value
        val s = ui.capture
        if (s.calibration == null || !s.orientationReady || !s.visionReady) {
            captureError("Сначала завершите калибровку и укажите, где находится a1.")
            return
        }
        if (s.stage == CaptureStage.Realign) {
            if (s.video == null && s.record && s.recordingFile == null && active?.video == null) {
                captureError("Запись можно включить только перед началом новой партии.")
            }
            _state.update { it.copy(capture = it.capture.copy(stage = CaptureStage.Live, error = null)) }
            return
        }

        val position = runCatching {
            if (s.standard) ChessPosition.parse(START_FEN)
            else ChessPosition.fromCells(s.cells, s.white, s.castle.ifEmpty { "-" }, s.enPassant.ifBlank { "-" })
        }.getOrElse { captureError(it.message ?: "Проверьте начальную позицию"); return }
        val id = UUID.randomUUID().toString()
        val file = if (s.record && s.video == null) File(app.filesDir, "recordings/$id.mp4").also {
            it.parentFile?.mkdirs()
        } else null
        active = SavedGame(id, System.currentTimeMillis(), ChessGame(position.fen), video = s.video?.toString())
        liveSince = SystemClock.elapsedRealtime()
        recordingSince = null
        lastDisputeAt = Long.MIN_VALUE
        _state.update { it.copy(capture = s.copy(stage = CaptureStage.Live, recordingFile = file,
            status = "Следим за доской", error = null), analysis = null, latencyMs = null) }
        publishGame()
        if (position.result != "*") finish(position.result)
        else if (s.video != null) replay(s.video)
    }

    fun recordingStarted() {
        recordingSince = SystemClock.elapsedRealtime()
    }

    fun recordingReady(file: File, valid: Boolean) {
        val current = active ?: return
        if (file.name != "${current.id}.mp4") return
        if (valid) active = current.copy(video = file.path)
        else _state.update { it.copy(notice = "Не удалось сохранить видеозапись") }
        publishGame()
    }

    fun cameraFailure() {
        captureError("Камеру не удалось открыть. Проверьте доступ или выберите видео.")
    }

    fun realign() {
        val s = _state.value.capture
        if (s.video != null) return
        _state.update { it.copy(capture = s.copy(stage = CaptureStage.Realign, mode = BoardInput.Auto,
            status = "Восстанавливаем положение доски", calibration = null, visionReady = false,
            orientationReady = false, orientationManual = false, manualCorners = emptyList(),
            revision = s.revision + 1, error = null)) }
    }

    fun finish(result: String = "*") {
        val current = active ?: return
        current.game.result = result
        videoJob?.cancel()
        _state.update { it.copy(page = Page.Review) }
        publishGame()
    }

    fun open(entity: GameEntity) {
        engineJob?.cancel()
        val saved = runCatching { entity.saved() }.getOrElse {
            _state.update { it.copy(notice = "Сохранённая партия повреждена") }
            return
        }
        active = saved
        _state.update { it.copy(page = Page.Review, analysis = null, analysisProgress = null,
            analysisError = null, notice = null, latencyMs = null) }
        publishGame(save = false)
    }

    fun correct(issue: Dispute, replacement: List<String>): String? {
        val current = active ?: return "Партия не найдена"
        val removed = runCatching { current.game.replace(issue.index, replacement, issue.timestampMs) }
            .getOrElse { return it.message ?: "Этот ход невозможен" }
        val issues = current.disputes.filterNot { it.index == issue.index }.toMutableList()
        if (removed.isNotEmpty()) {
            issues.removeAll { it.index >= current.game.moves.size }
            issues.add(Dispute(current.game.moves.size, removed.first().timestampMs, listOf(removed.map { it.uci })))
        }
        active = current.copy(disputes = issues)
        engineJob?.cancel()
        _state.update { it.copy(analysis = null, analysisProgress = null,
            notice = if (removed.isEmpty()) null else "Следующие ходы требуют повторной проверки.") }
        publishGame()
        return null
    }

    fun dismissNotice() { _state.update { it.copy(notice = null) } }
    fun pgn(): String? = active?.game?.pgn()

    fun analyze() {
        val current = active ?: return
        if (engineJob?.isActive == true) return
        val moves = current.game.moves.map { it.uci }
        _state.update { it.copy(analysisError = null, analysisProgress = 0 to moves.size + 1) }
        engineJob = viewModelScope.launch {
            try {
                val analysis = StockfishEngine(app).analyze(current.game.initialFen, moves) { done, total ->
                    _state.update { it.copy(analysisProgress = done to total) }
                }
                _state.update { it.copy(analysis = analysis, analysisProgress = null) }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                Log.e("BoardScan", "Stockfish analysis failed", e)
                _state.update { it.copy(analysisProgress = null, analysisError = "Stockfish не смог выполнить анализ.") }
            }
        }
    }

    private fun replay(uri: Uri) {
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            try {
                VideoFrames.read(app, uri, 200) { frame ->
                    process(frame, imported = true)
                    _state.value.page == Page.Capture
                }
                if (_state.value.page == Page.Capture) {
                    _state.update { it.copy(notice = "Запись закончилась. Проверьте ходы и задайте результат.") }
                    finish()
                }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) { captureError("Не удалось продолжить чтение видео") }
        }
    }

    private fun refreshVideoSetup() {
        val s = _state.value.capture
        val video = s.video ?: return
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            try {
                VideoFrames.read(app, video, 200) { frame -> process(frame, imported = true); false }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) { captureError("Не удалось прочитать кадр видео") }
        }
    }

    private suspend fun process(frame: GrayFrame, imported: Boolean): Unit = withContext(Dispatchers.Default) {
        frameLock.withLock {
            val ui = _state.value
            val s = ui.capture
            if (ui.page != Page.Capture || imported != (s.video != null)) return@withLock
            if (workerRevision != s.revision) {
                workerRevision = s.revision
                vision = BoardVision()
                recognizer = MoveRecognizer()
                preparedSession = null
                detectionTime = Long.MIN_VALUE
            }
            val ratio = frame.width.toFloat() / frame.height
            if (s.stage != CaptureStage.Live) {
                val preview = if (imported && s.videoPreview == null) videoBitmap(frame) else s.videoPreview
                var board = s.calibration
                if (board == null && s.mode == BoardInput.Auto) {
                    if (detectionTime == Long.MIN_VALUE || frame.timestampMs - detectionTime >= 420) {
                        detectionTime = frame.timestampMs
                        board = vision.detect(frame)
                    }
                }
                val reading = board?.let { vision.calibrate(frame, it, s.standard && !s.orientationManual && s.stage == CaptureStage.Setup) }
                val ready = reading?.phase == VisionPhase.READY
                val orientation = s.orientationManual || reading?.orientationConfident == true
                val cells = if (!s.standard && !s.positionEdited && ready)
                    reading.cells.map { it.piece ?: '.' } else s.cells
                val detectedColors = if (!s.standard && ready && orientation) {
                    reading.cells.mapIndexedNotNull { index, cell ->
                        val occupied = maxOf(cell.white, cell.black)
                        if (occupied >= .58f && occupied - cell.empty >= .20f) index to (cell.white > cell.black)
                        else null
                    }.toMap()
                } else emptyMap()
                withContext(Dispatchers.Main.immediate) {
                    updateCaptureIfCurrent(s) { latest ->
                        val status = when {
                            latest.mode == BoardInput.Corners || latest.mode == BoardInput.A1 -> latest.status
                            board == null -> "Ищем границы. Проверьте освещение и края доски"
                            !ready -> "Выровняйте камеру и добавьте света"
                            !orientation -> "Укажите a1 или поверните сетку"
                            else -> "Доска в кадре"
                        }
                        latest.copy(calibration = reading?.calibration ?: board, orientationReady = orientation,
                            visionReady = ready, frameRatio = ratio, videoPreview = preview, status = status,
                            cells = if (latest.positionEdited) latest.cells else cells, detectedColors = detectedColors)
                    }
                }
                return@withLock
            }
            val board = s.calibration ?: return@withLock
            if (preparedSession != ui.game?.id) {
                vision.confirmPosition(ui.position.cells.map { it.takeUnless { cell -> cell == '.' } }, board)
                preparedSession = ui.game?.id
            }
            val reading = vision.inspect(frame, board)
            val evidence = reading.cells.map { CellEvidence(it.empty, it.white, it.black, it.piece) }
            val signal = recognizer.observe(ui.position, BoardObservation(evidence, frame.timestampMs, reading.phase != VisionPhase.READY))
            withContext(Dispatchers.Main.immediate) {
                if (_state.value.game?.id != ui.game?.id || _state.value.position.fen != ui.position.fen) {
                    return@withContext
                }
                val status = when {
                    reading.phase == VisionPhase.DRIFTED -> "Доска сдвинулась. Восстановите разметку"
                    reading.phase == VisionPhase.OCCLUDED -> "Дождитесь, пока доска будет видна"
                    reading.phase == VisionPhase.LOW_CONTRAST -> "Добавьте света, чтобы были видны клетки"
                    signal.status == RecognitionStatus.CHECKING || reading.phase == VisionPhase.MOVING -> "Проверяем ход"
                    else -> "Следим за доской"
                }
                val updated = updateCaptureIfCurrent(s) { it.copy(status = status, frameRatio = ratio) }
                if (!updated) return@withContext
                val clockZero = recordingSince ?: liveSince
                val timestamp = if (imported) frame.timestampMs else (frame.timestampMs - clockZero).coerceAtLeast(0)
                val current = active ?: return@withContext
                if (signal.status == RecognitionStatus.CONFIRMED) {
                    for (move in signal.moves) {
                        if (current.game.result != "*") break
                        current.game.play(move, maxOf(timestamp, current.game.moves.lastOrNull()?.timestampMs ?: 0))
                    }
                    active = current.copy(disputes = current.disputes.filter { it.index < ui.moves.size })
                    val stableClock = signal.firstStableTimestampMs.takeUnless { imported || it == 0L }
                    _state.update { it.copy(stableFrameClock = stableClock) }
                    publishGame()
                    if (current.game.result != "*") finish(current.game.result)
                } else if (signal.alternatives.isNotEmpty() &&
                    (lastDisputeAt == Long.MIN_VALUE || frame.timestampMs - lastDisputeAt > 2_000)
                ) {
                    lastDisputeAt = frame.timestampMs
                    val issue = Dispute(ui.moves.size, timestamp, signal.alternatives)
                    active = current.copy(disputes = current.disputes.filterNot { it.index == issue.index } + issue)
                    publishGame()
                }
            }
        }
    }

    private fun videoBitmap(frame: GrayFrame): Bitmap {
        val gray = IntArray(frame.pixels.size) { i ->
            val l = frame.pixels[i].toInt() and 255
            (255 shl 24) or (l shl 16) or (l shl 8) or l
        }
        return Bitmap.createBitmap(gray, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    }

    private fun updateCaptureIfCurrent(previous: CaptureState, change: (CaptureState) -> CaptureState): Boolean {
        val ui = _state.value
        val s = ui.capture
        if (ui.page != Page.Capture || s.revision != previous.revision || s.stage != previous.stage) return false
        _state.value = ui.copy(capture = change(s))
        return true
    }

    private fun edit(change: (CaptureState) -> CaptureState) {
        _state.update { it.copy(capture = change(it.capture).copy(error = null)) }
    }

    private fun captureError(message: String) {
        _state.update { it.copy(capture = it.capture.copy(error = message)) }
    }

    private fun publishGame(save: Boolean = true) {
        val record = active ?: return
        val entity = record.entity()
        _state.update { it.copy(game = entity, moves = record.game.moves, position = record.game.position, disputes = record.disputes) }
        if (save) saveQueue.trySend(entity)
    }
}
