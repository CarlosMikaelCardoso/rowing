package com.example.rowing

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker.PoseLandmarkerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.atan2

class MainActivity : ComponentActivity() {

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var poseLandmarker: PoseLandmarker
    private var previewView: PreviewView? = null // Adicione um PreviewView no seu XML

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        previewView = findViewById(R.id.viewFinder)
        cameraExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

        setupPoseLandmarker() // (Descomente quando tiver configurado o arquivo .task)
    }

    private fun setupPoseLandmarker() {
        val baseOptions = com.google.mediapipe.tasks.core.BaseOptions.builder()
            .setModelAssetPath("pose_landmarker_full.task")
            .build()

        val options = PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setResultListener { result, _ ->
                // AQUI A MÁGICA ACONTECE
                result.landmarks().firstOrNull()?.let { landmarks ->
                    // Índices do MediaPipe: 23=Quadril Esq, 25=Joelho Esq, 27=Tornozelo Esq
                    // Se a câmera estiver do outro lado, use 24, 26, 28
                    val hip = landmarks[23]
                    val knee = landmarks[25]
                    val ankle = landmarks[27]

                    val kneeAngle = calculateAngle(
                        hip.x(), hip.y(),
                        knee.x(), knee.y(),
                        ankle.x(), ankle.y()
                    )

                    analyzeRowingStroke(kneeAngle)
                }
            }
            .setErrorListener { error -> Log.e("RowingApp", "Erro MP: ${error.message}") }
            .build()

        poseLandmarker = PoseLandmarker.createFromOptions(this, options)
    }

    // Função simples para calcular ângulo entre 3 pontos
    private fun calculateAngle(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Double {
        val radians = atan2(cy - by, cx - bx) - atan2(ay - by, ax - bx)
        var angle = Math.toDegrees(radians.toDouble())
        angle = Math.abs(angle)
        if (angle > 180.0) angle = 360.0 - angle
        return angle
    }

    // Lógica básica de contagem de voga
    private var isCatchPhase = false
    private var strokes = 0
    private var lastStrokeTime = 0L

    private fun analyzeRowingStroke(kneeAngle: Double) {
        // No remo (ataque/catch), o joelho está comprimido (ângulo agudo, ex: < 45 graus visualmente relativo)
        // Na finalização, perna esticada (ângulo obtuso, > 160 graus)

        // Ajuste esses limiares testando na prática, pois depende da posição da câmera
        val catchThreshold = 50.0
        val finishThreshold = 160.0

        if (kneeAngle < catchThreshold && !isCatchPhase) {
            isCatchPhase = true // Entrou no ataque
        } else if (kneeAngle > finishThreshold && isCatchPhase) {
            // Completou uma remada (perna esticou)
            isCatchPhase = false
            strokes++

            // Calcula SPM (Strokes Per Minute)
            val currentTime = System.currentTimeMillis()
            if (lastStrokeTime > 0) {
                val timeDiffSec = (currentTime - lastStrokeTime) / 1000.0
                val spm = 60.0 / timeDiffSec
                Log.d("RowingApp", "Remada #$strokes | SPM: ${"%.1f".format(spm)} | Angulo Joelho: ${"%.0f".format(kneeAngle)}")
            }
            lastStrokeTime = currentTime
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build()
                .also { it.setSurfaceProvider(previewView?.surfaceProvider) }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processImage(imageProxy)
                    }
                }

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageAnalyzer
                )
            } catch (exc: Exception) {
                Log.e("RowingApp", "Erro ao abrir câmera", exc)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processImage(imageProxy: ImageProxy) {
        val bitmapBuffer = BitmapImageBuilder(imageProxy.toBitmap()).build()
        // O timestamp é crucial para o modo LIVE_STREAM
        poseLandmarker.detectAsync(bitmapBuffer, System.currentTimeMillis())
        imageProxy.close()
    }
}