package com.example.mlar

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatSpinner
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.DepthPoint
import com.google.ar.core.Session
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var poseDetector: PoseDetector
    private lateinit var cameraExecutor: ExecutorService
    private var job: Job? = null


    private var session: Session?=null

    var   cameraProvider: ProcessCameraProvider?=null
    var poseOverlay: PoseOverlayView?=null
    lateinit var torso_areaView: TextView
    lateinit var   cameraSelector: CameraSelector
    private lateinit var imageAnalyzer: ImageAnalysis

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

        checkARavailability()




        previewView = findViewById(R.id.previewView)
        cameraExecutor = Executors.newSingleThreadExecutor()
        val imageresultlauncher= registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && result.data != null) {
                val imageuri = result.data?.data?:""
                val bitmap= getBitmap(imageuri as Uri)


            }
        }




        // ML Kit Pose detector setup
        val options = PoseDetectorOptions.Builder()
            .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
            .build()

        poseDetector = PoseDetection.getClient(options)
        val spinnerview=findViewById<AppCompatSpinner>(R.id.spinner)
    //Spinner code
        val cameras= arrayOf("Back camera", "Front camera")
        val adapter = ArrayAdapter(this@MainActivity, R.layout.spinner_selected_item,cameras)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinnerview.adapter=adapter
        spinnerview.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {


                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {

                    cameraSelector = if (position == 0) {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    } else {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    }

                    startCamera()
                }

                override fun onNothingSelected(parent: AdapterView<*>) {
                    cameraSelector= CameraSelector.DEFAULT_BACK_CAMERA
                }
            }





        // Request camera permission
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {

            startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        val capturebutton= findViewById<Button>(R.id.capture)
        val retrybutton = findViewById<Button>(R.id.retry)
        try {
            capturebutton.setOnClickListener{
                imageAnalyzer.clearAnalyzer()
                cameraProvider?.unbindAll()
            }
            retrybutton.setOnClickListener{
                recreate()            }


        }
        catch(e:Exception){
            Log.d("exception",e.message.toString())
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
                 cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                 imageAnalyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalyzer.setAnalyzer(cameraExecutor) { imageProxy ->
                    processImage(imageProxy)


                }

             //   val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

                cameraProvider?.unbindAll()

                cameraProvider?.bindToLifecycle(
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
                    runOnUiThread {
                        poseOverlay?.setPose(pose)
                    }

                    try {
                        val leftShoulder = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER)
                        val rightShoulder = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER)
                        val leftHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP)

                        val focalLengthPx = getFocalLengthInPixels(imageProxy.width)
                        val config = Config(session)
                     //   config.de

                        // Runs on background thread
                        job?.cancel()
                        job =lifecycleScope.launch (Dispatchers.Default) {

                            repeatOnLifecycle(Lifecycle.State.STARTED) {

                                try {
                                    // works on the principle of pin hole camer model


                                    // val rightHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP)

                                    val pixelShoulderWidth = distance(leftShoulder, rightShoulder)
                                    val pixelTorsoHeight = distance(leftShoulder, leftHip!!)


                                    val realShoulderWidth = 0.40f   // 40 cm average adult

                                    val depth =
                                        (realShoulderWidth * focalLengthPx) / pixelShoulderWidth

                                    val realWidth = (pixelShoulderWidth / focalLengthPx) * depth
                                    val realHeight = (pixelTorsoHeight / focalLengthPx) * depth


                                    val area = realWidth * realHeight
                                    val type = classifyBodySize(area)

                                    runOnUiThread { torso_areaView.text = "Body Type: $type" }




                                    Log.d("AREA", "Estimated Torso Area = $area m²")

                                } catch (e: Exception) {
                                    Log.d("exception", e.message.toString())
                                    // Log.d("exceptionstacktrace",e.stackTrace.toString())
                                    runOnUiThread { torso_areaView.text = "Body Type:" }


                                }
                            }
                        }

                    }
                    catch (e: Exception){
                        println(e.printStackTrace())
                        Log.d("exception",e.message.toString())
                        torso_areaView.text = "Body Type:"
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

    // Using Euclid's formula to calculate the distance between two points in 2d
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

    override fun onResume() {
        super.onResume()

        if (session == null) {
            session = Session(this)

            val config = Config(session)
            config.depthMode = Config.DepthMode.AUTOMATIC
            session?.configure(config)
        }

        session?.resume()
    }

    override fun onPause() {
        super.onPause()
        session?.pause()
    }

// Returns focus point of camera to convert actual distance into pixels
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

        val sensorSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE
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
            area < 0.30f -> "Small"
            area < 0.50f -> "Medium"
            area<0.60f -> "Large"
            else -> "Extra Large"
        }
    }

    fun getBitmap(uri: Uri): Bitmap{
        return MediaStore.Images.Media.getBitmap(contentResolver,uri)
    }

    fun checkARavailability(): Boolean{
        return when(ArCoreApk.getInstance().checkAvailability(this)){
            ArCoreApk.Availability.UNKNOWN_ERROR -> false
            ArCoreApk.Availability.UNKNOWN_CHECKING -> false
            ArCoreApk.Availability.UNKNOWN_TIMED_OUT -> false
            ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> false
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> when (ArCoreApk.getInstance().requestInstall(this, true)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> {
                    Log.i("sas", "ARCore installation requested.")
                    false
                }
                ArCoreApk.InstallStatus.INSTALLED -> true


            }

            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD -> false
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> true
        }

        }
    }
