package com.boardscan.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as DrawSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.boardscan.BoardInput
import com.boardscan.BoardScanModel
import com.boardscan.CaptureState
import com.boardscan.vision.GrayFrame
import com.boardscan.vision.Point
import com.boardscan.vision.toGrayFrame
import java.io.File
import java.util.concurrent.Executors

@Composable
internal fun CameraSurface(state: CaptureState, model: BoardScanModel, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.clip(shape).background(Color(0xFF0A0D15)).border(1.dp, Line, shape)) {
        if (state.video != null) {
            val videoPreview = state.videoPreview
            if (videoPreview != null) Image(
                videoPreview.asImageBitmap(), contentDescription = "Кадр выбранного видео",
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
            )
            else Mono("ЗАГРУЖАЕМ КАДР", modifier = Modifier.align(Alignment.Center))
            if (videoPreview != null) BoardOverlay(state, model::cameraTap)
        } else {
            val context = LocalContext.current
            var permitted by remember {
                mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
            if (permitted) {
                CameraPreview(
                    modifier = Modifier.fillMaxSize(),
                    target = state.recordingFile,
                    videoEnabled = state.record,
                    onFrame = model::submit,
                    onError = model::cameraFailure,
                    onRecordingStarted = model::recordingStarted,
                    onRecordingReady = model::recordingReady,
                )
                BoardOverlay(state, model::cameraTap)
            } else {
                LaunchedEffect(Unit) { permission.launch(Manifest.permission.CAMERA) }
                Action("Разрешить камеру", { permission.launch(Manifest.permission.CAMERA) },
                    Modifier.align(Alignment.Center), icon = "scan")
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun CameraPreview(
    modifier: Modifier,
    target: File?,
    videoEnabled: Boolean,
    onFrame: (GrayFrame) -> Unit,
    onError: () -> Unit,
    onRecordingStarted: () -> Unit,
    onRecordingReady: (File, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }
    val capture = remember { VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HD)).build()) }
    var bound by remember { mutableStateOf(false) }
    var recorderBound by remember { mutableStateOf(false) }
    val frameCallback by rememberUpdatedState(onFrame)
    val errorCallback by rememberUpdatedState(onError)
    val startCallback by rememberUpdatedState(onRecordingStarted)
    val doneCallback by rememberUpdatedState(onRecordingReady)
    val recording = remember { arrayOfNulls<Recording>(1) }

    AndroidView(factory = { view }, modifier = modifier)

    DisposableEffect(view, owner, videoEnabled) {
        val future = ProcessCameraProvider.getInstance(context)
        val main = ContextCompat.getMainExecutor(context)
        val worker = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        var disposed = false
        var preview: Preview? = null
        var analysis: ImageAnalysis? = null

        fun tryBind() {
            val cameraProvider = provider ?: return
            val viewport = view.viewPort ?: return
            if (disposed || bound) return
            try {
                val previewUseCase = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysisUseCase = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    ).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysisUseCase.setAnalyzer(worker) { image ->
                    try { frameCallback(image.toGrayFrame(maxEdge = 840)) }
                    catch (error: RuntimeException) { Log.w("BoardScan", "Camera frame unavailable", error) }
                    finally { image.close() }
                }
                preview = previewUseCase
                analysis = analysisUseCase
                fun group(includeVideo: Boolean) = UseCaseGroup.Builder().setViewPort(viewport)
                    .addUseCase(previewUseCase).addUseCase(analysisUseCase).apply {
                        if (includeVideo) addUseCase(capture)
                    }.build()
                if (videoEnabled) {
                    try {
                        cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group(true))
                        recorderBound = true
                    } catch (error: IllegalArgumentException) {
                        Log.w("BoardScan", "Device cannot bind simultaneous recording and analysis", error)
                        cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group(false))
                    }
                } else cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group(false))
                bound = true
            } catch (error: RuntimeException) {
                Log.e("BoardScan", "Camera binding failed", error)
                errorCallback()
            }
        }

        val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> tryBind() }
        view.addOnLayoutChangeListener(layout)
        future.addListener({
            if (!disposed) {
                try { provider = future.get(); tryBind() }
                catch (error: Exception) { errorCallback() }
            }
        }, main)
        onDispose {
            disposed = true
            bound = false
            recorderBound = false
            recording[0]?.stop()
            recording[0] = null
            view.removeOnLayoutChangeListener(layout)
            analysis?.clearAnalyzer()
            provider?.let { cameraProvider ->
                preview?.let { cameraProvider.unbind(it) }
                analysis?.let { cameraProvider.unbind(it) }
                cameraProvider.unbind(capture)
            }
            worker.shutdown()
        }
    }

    LaunchedEffect(target, bound, recorderBound) {
        if (!bound || target == null || recording[0] != null) return@LaunchedEffect
        if (!recorderBound) {
            doneCallback(target, false)
            return@LaunchedEffect
        }
        try {
            recording[0] = capture.output.prepareRecording(context, FileOutputOptions.Builder(target).build())
                .start(ContextCompat.getMainExecutor(context)) { event ->
                    when (event) {
                        is VideoRecordEvent.Start -> startCallback()
                        is VideoRecordEvent.Finalize -> {
                            recording[0] = null
                            doneCallback(target, !event.hasError() || target.length() > 1024)
                        }
                        else -> Unit
                    }
                }
        } catch (error: RuntimeException) {
            Log.e("BoardScan", "Video recording failed", error)
            doneCallback(target, false)
        }
    }
}

@Composable
private fun BoardOverlay(state: CaptureState, onTap: (Point) -> Unit) {
    val ratio = state.frameRatio.coerceIn(.2f, 5f)
    fun bounds(width: Float, height: Float): Pair<Offset, DrawSize> {
        val w = minOf(width, height * ratio)
        val h = w / ratio
        return Offset((width - w) / 2, (height - h) / 2) to DrawSize(w, h)
    }
    val input = if (state.mode == BoardInput.Auto) Modifier else Modifier.pointerInput(state.mode, ratio) {
        detectTapGestures { p ->
            val (origin, frame) = bounds(size.width.toFloat(), size.height.toFloat())
            val x = (p.x - origin.x) / frame.width
            val y = (p.y - origin.y) / frame.height
            if (x in 0f..1f && y in 0f..1f) onTap(Point(x, y))
        }
    }
    Canvas(Modifier.fillMaxSize().then(input)) {
        val (origin, frame) = bounds(size.width, size.height)
        fun locate(p: Point) = origin + Offset(p.x * frame.width, p.y * frame.height)
        val color = if (state.visionReady) Color(0xFF80BDFF) else Color(0xFFECF4FF)
        val stroke = 1.dp.toPx()
        val cal = state.calibration
        if (cal != null) {
            for (i in 0..8) {
                val f = i / 8f
                val weight = if (i == 0 || i == 8) stroke * 2.2f else stroke
                val lineColor = color.copy(alpha = if (i == 0 || i == 8) .92f else .57f)
                drawLine(lineColor, locate(cal.gridPoint(f, 0f)), locate(cal.gridPoint(f, 1f)), weight)
                drawLine(lineColor, locate(cal.gridPoint(0f, f)), locate(cal.gridPoint(1f, f)), weight)
            }
            if (state.orientationReady) {
                val center = locate(cal.squareCenter(0))
                drawCircle(color, 5.dp.toPx(), center)
                drawCircle(Color(0xFF12264B), 2.dp.toPx(), center)
            }
        } else if (state.manualCorners.isNotEmpty()) {
            val points = state.manualCorners.map(::locate)
            points.zipWithNext().forEach { (a, b) -> drawLine(color, a, b, stroke * 2) }
            points.forEach { drawCircle(color, 5.dp.toPx(), it) }
        }
    }
}
