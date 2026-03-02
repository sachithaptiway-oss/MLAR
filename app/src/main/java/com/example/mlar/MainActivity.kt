package com.example.mlar

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var poseDetector: PoseDetector
    private lateinit var cameraExecutor: ExecutorService
    var poseOverlay: PoseOverlayView?=null
    lateinit var torso_areaView: TextView

    private val requestPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                startCamera()
            } else {
                Toast.makeText(this, "Camera permission required", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        torso_areaView=findViewById(R.id.torso_area)

       poseOverlay= PoseOverlayView(this,null)
        poseOverlay = findViewById(R.id.poseOverlay)


        previewView = findViewById(R.id.previewView)
        cameraExecutor = Executors.newSingleThreadExecutor()

        // ML Kit Pose detector setup
        val options = PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build()

        poseDetector = PoseDetection.getClient(options)


        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {

        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            Toast.makeText(this, "No camera available on this device", Toast.LENGTH_LONG).show()
            return
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({

            try {
                val cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalyzer.setAnalyzer(cameraExecutor) { imageProxy ->
                    processImage(imageProxy)
                }

                val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

                cameraProvider.unbindAll()

                cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalyzer
                )

            } catch (e: Exception) {
                Log.e("CAMERA", "Binding failed: ${e.message}")
            }

        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("SetTextI18n")
    @OptIn(ExperimentalGetImage::class)
    private fun processImage(imageProxy: ImageProxy) {


        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        try {
            val image = InputImage.fromMediaImage(
                mediaImage,
                imageProxy.imageInfo.rotationDegrees
            )

            poseDetector.process(image)
                .addOnSuccessListener { pose ->
                    poseDetector.process(image)

                    try {
                        val leftShoulder =
                            pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
                        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
                        val leftHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)
                        val rightHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)

                        // calculatearea(leftShoulder,rightShoulder,leftHip,rightHip)
                        val pixelShoulderWidth = distance(leftShoulder, rightShoulder)
                        val pixelTorsoHeight = distance(leftShoulder, leftHip!!)

                        val focalLengthPx = getFocalLengthInPixels(imageProxy.width)

                        val realShoulderWidth = 0.40f   // 40 cm average adult

                        val depth = (realShoulderWidth * focalLengthPx) / pixelShoulderWidth

                        val realWidth = (pixelShoulderWidth / focalLengthPx) * depth
                        val realHeight = (pixelTorsoHeight / focalLengthPx) * depth


                        val area = realWidth * realHeight
                        val type= classifyBodySize(area)
                        torso_areaView.text = "estimated area = $area m² and bodytype is $type"


                        Log.d("AREA", "Estimated Torso Area = $area m²")


                    }
                    catch (e: Exception){
                        println(e.printStackTrace())
                        Log.d("exception",e.message.toString())
                    }


                }
                .addOnSuccessListener { pose ->
                    runOnUiThread {
                        poseOverlay?.setPose(pose)
                    }
                }
                .addOnFailureListener {
                    Log.e("POSE", "Detection failed: ${it.message}")
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }

        } catch (e: Exception) {
            Log.e("POSE", "Processing crash: ${e.message}")
            imageProxy.close()
        }
    }
    private fun distance(p1: PoseLandmark?, p2: PoseLandmark?): Float {
        val dx = p1?.position?.x?.minus(p2?.position?.x?:0.toFloat())
        val dy = p1?.position?.y?.minus(p2?.position?.y?:0.toFloat())
        try {
            return kotlin.math.sqrt(dx?.times(dx)?.plus(dy?.times(dy) ?: 0.toFloat()) ?: 0.toFloat())

        }catch (e: ArithmeticException){
            Log.d("arithemetic exception",e.message.toString())

        }
        return 0.toFloat()
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        poseDetector.close()
    }

    fun calculatearea(leftShoulder: PoseLandmark, rightShoulder: PoseLandmark, leftHip: PoseLandmark, rightHip: PoseLandmark){

    }
    private fun getFocalLengthInPixels(imageWidthPx: Int): Float {

        val cameraManager =
            getSystemService(Context.CAMERA_SERVICE) as CameraManager

        val cameraId = cameraManager.cameraIdList.first()

        val characteristics =
            cameraManager.getCameraCharacteristics(cameraId)

        val focalLengths =
            characteristics.get(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
            )

        val sensorSize =
            characteristics.get(
                CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
            )

        if (focalLengths == null || sensorSize == null) {
            return imageWidthPx.toFloat()
        }

        val focalLengthMm = focalLengths[0]
        val sensorWidthMm = sensorSize.width

        return (focalLengthMm * imageWidthPx) / sensorWidthMm
    }
    fun classifyBodySize(area: Float): String {
        return when {
            area < 0.40f -> "Small"
            area < 0.60f -> "Medium"
            else -> "Large"
        }
    }
}