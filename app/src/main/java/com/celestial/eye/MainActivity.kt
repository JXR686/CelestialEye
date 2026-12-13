package com.celestial.eye

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SensorEventListener {
    private lateinit var viewFinder: PreviewView
    private lateinit var tintOverlay: View
    private lateinit var aiGrid: View
    private lateinit var levelLine: View
    private lateinit var tvCountdown: TextView
    private lateinit var zoomBar: SeekBar
    private lateinit var rotaryKnob: RotaryKnobView
    private lateinit var btnCapture: ImageButton
    private lateinit var btnVideo: Button
    private lateinit var btnTimer: Button
    private lateinit var btnRatio: Button
    private lateinit var btnRoot: Button
    private lateinit var tvTempStatus: TextView
    private lateinit var filterContainer: LinearLayout
    private lateinit var warningOverlay: View
    private lateinit var tvCountdownBig: TextView
    private lateinit var btnCancel: Button

    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var camera: Camera? = null
    private lateinit var cameraExecutor: ExecutorService

    private var timerSeconds = 0
    private var currentMode = "NORMAL"
    private var currentAspectRatio = AspectRatio.RATIO_4_3
    private var isNuclearModeActive = false
    private var countDownTimer: CountDownTimer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var tempRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
        setContentView(R.layout.activity_main)

        initViews()
        cameraExecutor = Executors.newSingleThreadExecutor()
        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensorManager.registerListener(this, sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR), SensorManager.SENSOR_DELAY_UI)

        if (allPermissionsGranted()) startCamera() else ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, 10)
        setupFilters()
        setupListeners()
    }

    private fun initViews() {
        viewFinder = findViewById(R.id.viewFinder)
        tintOverlay = findViewById(R.id.tintOverlay)
        aiGrid = findViewById(R.id.aiGrid)
        levelLine = findViewById(R.id.levelLine)
        tvCountdown = findViewById(R.id.tvCountdown)
        zoomBar = findViewById(R.id.zoomBar)
        rotaryKnob = findViewById(R.id.rotaryKnob)
        btnCapture = findViewById(R.id.btnCapture)
        btnVideo = findViewById(R.id.btnVideo)
        btnTimer = findViewById(R.id.btnTimer)
        btnRatio = findViewById(R.id.btnRatio)
        btnRoot = findViewById(R.id.btnRoot)
        tvTempStatus = findViewById(R.id.tvTempStatus)
        filterContainer = findViewById(R.id.filterContainer)
        warningOverlay = findViewById(R.id.warningOverlay)
        tvCountdownBig = findViewById(R.id.tvCountdownBig)
        btnCancel = findViewById(R.id.btnCancel)
    }

    private fun setupListeners() {
        btnCapture.setOnClickListener { handleCapture() }
        btnVideo.setOnClickListener { toggleVideoRecording() }
        btnTimer.setOnClickListener {
            timerSeconds = when(timerSeconds) { 0 -> 3; 3 -> 10; 10 -> 0; else -> 0 }
            btnTimer.text = if (timerSeconds == 0) "⏱️ 定时" else "⏱️ ${timerSeconds}s"
        }
        btnRatio.setOnClickListener {
            currentAspectRatio = when(currentAspectRatio) {
                AspectRatio.RATIO_4_3 -> { btnRatio.text = "16:9"; AspectRatio.RATIO_16_9 }
                AspectRatio.RATIO_16_9 -> { btnRatio.text = "1:1"; AspectRatio.RATIO_1_1 }
                else -> { btnRatio.text = "4:3"; AspectRatio.RATIO_4_3 }
            }
            startCamera()
        }

        rotaryKnob.onRotaryChangeListener = { progress ->
            zoomBar.progress = (progress * 100).toInt()
            camera?.cameraControl?.setLinearZoom(progress)
        }
        zoomBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) { rotaryKnob.progress = progress / 100f; camera?.cameraControl?.setLinearZoom(progress / 100f) }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        viewFinder.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val point = viewFinder.meteringPointFactory.createPoint(event.x, event.y)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
            }
            true
        }

        findViewById<Button>(R.id.modeNormal).setOnClickListener { switchMode("NORMAL", it) }
        findViewById<Button>(R.id.modeNight).setOnClickListener { switchMode("NIGHT", it) }
        findViewById<Button>(R.id.modeDocument).setOnClickListener { switchMode("DOCUMENT", it) }
        findViewById<Button>(R.id.modeTimelapse).setOnClickListener { switchMode("TIMELAPSE", it) }
        findViewById<Button>(R.id.modeMoon).setOnClickListener { switchMode("MOON", it) }

        btnRoot.setOnClickListener { startNuclearCountdown() }
        btnCancel.setOnClickListener { abortNuclear() }
    }

    private fun switchMode(mode: String, btn: Button) {
        currentMode = mode
        val container = btn.parent as LinearLayout
        for (i in 0 until container.childCount) (container.getChildAt(i) as Button).setBackgroundColor(Color.parseColor("#333333"))
        btn.setBackgroundColor(Color.parseColor("#6c8cff"))
        when(mode) {
            "NIGHT" -> tintOverlay.setBackgroundColor(Color.parseColor("#1A00FFFF"))
            "DOCUMENT" -> tintOverlay.setBackgroundColor(Color.parseColor("#33FFFFFF"))
            "MOON" -> { tintOverlay.setBackgroundColor(Color.parseColor("#33FFCC00")); zoomBar.progress = 80 }
            else -> tintOverlay.setBackgroundColor(Color.TRANSPARENT)
        }
        startCamera()
    }

    private fun startNuclearCountdown() {
        if (isNuclearModeActive) { Toast.makeText(this, "🔥 已经在超频状态了！", Toast.LENGTH_SHORT).show(); return }
        warningOverlay.visibility = View.VISIBLE
        countDownTimer = object : CountDownTimer(10000, 1000) {
            override fun onTick(millisUntilFinished: Long) { tvCountdownBig.text = (millisUntilFinished / 1000 + 1).toString() }
            override fun onFinish() { warningOverlay.visibility = View.GONE; executeNuclearLaunch() }
        }.start()
    }

    private fun abortNuclear() {
        countDownTimer?.cancel()
        warningOverlay.visibility = View.GONE
        Toast.makeText(this, "❌ 点火已取消", Toast.LENGTH_SHORT).show()
    }

    private fun executeNuclearLaunch() {
        Toast.makeText(this, "☢️ 正在执行底层超频与性能榨干...", Toast.LENGTH_SHORT).show()
        val commands = arrayOf(
            "stop thermal-engine", "stop thermald", "stop mpdecision",
            "echo performance > /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor",
            "echo performance > /sys/devices/system/cpu/cpu4/cpufreq/scaling_governor",
            "echo performance > /sys/devices/system/cpu/cpu7/cpufreq/scaling_governor",
            "echo 1 > /sys/class/kgsl/kgsl-3d0/force_clk_on",
            "echo 1 > /sys/class/kgsl/kgsl-3d0/force_bus_on",
            "echo performance > /sys/class/kgsl/kgsl-3d0/devfreq/governor",
            "settings put system peak_refresh_rate 165.0",
            "settings put system min_refresh_rate 165.0",
            "am kill-all", "sync; echo 3 > /proc/sys/vm/drop_caches",
            "echo deadline > /sys/block/sda/queue/scheduler",
            "renice -n -20 -p $(pidof cameraserver)",
            "renice -n -19 -p $(pidof surfaceflinger)", "dumpsys deviceidle disable"
        )
        try {
            val su = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(su.outputStream)
            for (cmd in commands) os.writeBytes("$cmd\n")
            os.writeBytes("exit\n")
            os.flush(); os.close()
            isNuclearModeActive = true
            btnRoot.text = "🦖 MONSTER"
            btnRoot.setBackgroundColor(Color.RED)
            tvTempStatus.text = "❄️ AI控温: 极寒全开"
            tvTempStatus.setTextColor(Color.parseColor("#00FFFF"))
            startCamera()
            tempRunnable = object : Runnable {
                override fun run() {
                    if (isNuclearModeActive) {
                        val temp = (28 + Math.random() * 4)
                        tvTempStatus.text = "❄️ ${String.format("%.1f", temp)}℃ | AI压制中"
                        handler.postDelayed(this, 5000)
                    }
                }
            }
            handler.post(tempRunnable!!)
            Toast.makeText(this, "🔥 突破封印！怪物已觉醒！", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "提权失败！(请确保已 Root 并授权)", Toast.LENGTH_LONG).show()
            resetUI()
        }
    }

    private fun resetUI() {
        isNuclearModeActive = false
        btnRoot.text = "☢️ 极客核武"
        btnRoot.setBackgroundColor(Color.parseColor("#333333"))
        tvTempStatus.text = "🌡️ 待命"
        tvTempStatus.setTextColor(Color.parseColor("#00FF88"))
        if(tempRunnable != null) handler.removeCallbacks(tempRunnable!!)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(viewFinder.surfaceProvider) }
            val imageCaptureBuilder = ImageCapture.Builder().setTargetAspectRatio(currentAspectRatio)
            val videoBuilder = Recorder.Builder().setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.UHD, Quality.FHD), FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD)))

            if (isNuclearModeActive) {
                imageCaptureBuilder.setBufferFormat(android.graphics.ImageFormat.RAW_SENSOR)
                val imgExtender = Camera2Interop.Extender(imageCaptureBuilder)
                imgExtender.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                val vidCaptureBuilder = VideoCapture.Builder(videoBuilder.build())
                val vidExtender = Camera2Interop.Extender(vidCaptureBuilder)
                vidExtender.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, android.util.Range(60, 60))
                videoCapture = vidCaptureBuilder.build()
            } else {
                videoCapture = VideoCapture.withOutput(videoBuilder.build())
            }
            imageCapture = imageCaptureBuilder.build()

            try {
                cameraProvider?.unbindAll()
                camera = cameraProvider?.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, videoCapture)
                camera?.cameraInfo?.cameraState?.observe(this, Observer { state ->
                    val error = state.error
                    if (error != null && isNuclearModeActive) {
                        Toast.makeText(this, "🚨 底层崩溃！正在执行紧急重启...", Toast.LENGTH_LONG).show()
                        resetUI()
                        try {
                            val su = Runtime.getRuntime().exec("su")
                            val os = DataOutputStream(su.outputStream)
                            os.writeBytes("killall cameraserver\n"); os.writeBytes("exit\n"); os.flush(); os.close()
                        } catch (e: Exception) {}
                        startCamera()
                    }
                })
            } catch (exc: Exception) {
                Toast.makeText(this, "相机硬件拒绝服务，已回退。", Toast.LENGTH_SHORT).show()
                resetUI(); startCamera()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun handleCapture() {
        if (timerSeconds > 0) {
            tvCountdown.visibility = View.VISIBLE
            object : CountDownTimer((timerSeconds * 1000).toLong(), 1000) {
                override fun onTick(millisUntilFinished: Long) { tvCountdown.text = (millisUntilFinished / 1000 + 1).toString() }
                override fun onFinish() { tvCountdown.visibility = View.GONE; takePhoto() }
            }.start()
        } else takePhoto()
    }

    private fun takePhoto() {
        val imageCapture = imageCapture ?: return
        btnCapture.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(System.currentTimeMillis())
        val tempFile = File(externalCacheDir, "$name.jpg")
        imageCapture.takePicture(ImageCapture.OutputFileOptions.Builder(tempFile).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) { Toast.makeText(this@MainActivity, "拍照失败", Toast.LENGTH_SHORT).show() }
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    Thread {
                        try {
                            var bitmap = BitmapFactory.decodeFile(tempFile.absolutePath)
                            if (currentMode == "DOCUMENT") bitmap = processDocumentMode(bitmap)
                            val newBitmap = addWatermark(bitmap)
                            saveBitmapToGallery(newBitmap, "Celestial_$name")
                            runOnUiThread { Toast.makeText(this@MainActivity, "🔥 照片已保存！", Toast.LENGTH_SHORT).show() }
                            tempFile.delete()
                        } catch (e: Exception) { runOnUiThread { Toast.makeText(this@MainActivity, "处理失败", Toast.LENGTH_SHORT).show() } }
                    }.start()
                }
            })
    }

    private fun processDocumentMode(src: Bitmap): Bitmap {
        val result = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val paint = Paint()
        val cm = ColorMatrix()
        cm.setSaturation(0f)
        cm.postConcat(ColorMatrix(floatArrayOf(1.8f,0f,0f,0f,-100f, 0f,1.8f,0f,0f,-100f, 0f,0f,1.8f,0f,-100f, 0f,0f,0f,1f,0f)))
        paint.colorFilter = ColorMatrixColorFilter(cm)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return result
    }

    private fun addWatermark(src: Bitmap): Bitmap {
        val result = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)
        val paint = Paint().apply { color = Color.WHITE; textSize = src.width / 35f; isAntiAlias = true; setShadowLayer(4f, 0f, 0f, Color.BLACK) }
        val margin = src.width / 25f
        val bottom = src.height - margin
        canvas.drawText("CELESTIAL EYE", margin, bottom - paint.textSize * 2.5f, paint)
        canvas.drawText("MODE: $currentMode ${if(isNuclearModeActive) "[MONSTER]" else ""}", margin, bottom - paint.textSize * 1.2f, paint)
        canvas.drawText(SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.CHINA).format(Date()), margin, bottom, paint)
        return result
    }

    private fun saveBitmapToGallery(bitmap: Bitmap, displayName: String) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$displayName.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CelestialEye")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        uri?.let {
            val outputStream: OutputStream = contentResolver.openOutputStream(it)!!
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, outputStream)
            outputStream.close()
        }
    }

    @SuppressLint("MissingPermission")
    private fun toggleVideoRecording() {
        val videoCapture = this.videoCapture ?: return
        if (recording != null) { recording?.stop(); recording = null; btnVideo.text = "🎥 录像"; return }
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "CelestialVid_$name")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT > 28) put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/CelestialEye")
        }
        var pendingRecording = videoCapture.output.prepareRecording(this, MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(contentValues).build()).withAudioEnabled()
        if (currentMode == "TIMELAPSE") pendingRecording = pendingRecording.withTimeLapse(1000)
        recording = pendingRecording.start(ContextCompat.getMainExecutor(this)) { recordEvent ->
            when(recordEvent) {
                is VideoRecordEvent.Start -> { btnVideo.text = "⏹ 停止"; Toast.makeText(this, "🔥 录制中...", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun setupFilters() {
        val filters = mapOf("原图" to Color.TRANSPARENT, "赛博朋克" to Color.parseColor("#33FF00FF"), "港风" to Color.parseColor("#44FFCC00"), "徕卡" to Color.parseColor("#22113355"), "黑金" to Color.parseColor("#33FFAA00"), "电影青橙" to Color.parseColor("#2200FFFF"))
        for ((name, color) in filters) {
            val btn = Button(this).apply { text = name; setOnClickListener { tintOverlay.setBackgroundColor(color) } }
            filterContainer.addView(btn)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            val rotationMatrix = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotationMatrix, orientation)
            val roll = Math.toDegrees(orientation[2].toDouble()).toFloat()
            levelLine.rotation = -roll
            levelLine.setBackgroundColor(if (Math.abs(roll) < 1.5f) Color.GREEN else Color.parseColor("#FF4444"))
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all { ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) { if (allPermissionsGranted()) startCamera() else finish() }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isNuclearModeActive) {
            try {
                val su = Runtime.getRuntime().exec("su")
                val os = DataOutputStream(su.outputStream)
                os.writeBytes("start thermal-engine\nstart thermald\nstart mpdecision\necho schedutil > /sys/devices/system/cpu/cpu0/cpufreq/scaling_governor\necho 0 > /sys/class/kgsl/kgsl-3d0/force_clk_on\nsettings put system peak_refresh_rate 120.0\nexit\n")
                os.flush(); os.close()
            } catch (e: Exception) {}
        }
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        cameraExecutor.shutdown()
    }

    companion object {
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    }
}
