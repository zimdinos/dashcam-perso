package fr.perso.dashcam

import android.app.*
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ConcurrentCamera.SingleCameraConfig
import androidx.camera.lifecycle.ExperimentalCameraProviderConfiguration
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.lifecycle.LifecycleService

class DashService : LifecycleService() {
    private val handler = Handler(Looper.getMainLooper())
    private val captures = mutableMapOf<String, VideoCapture<Recorder>>()
    private val recordings = mutableListOf<Recording>()
    private var provider: ProcessCameraProvider? = null
    private var started = false
    private var segmentMin = 20
    private val keep get() = (60 + segmentMin - 1) / segmentMin  // au moins 1 h gardée
    private var destroyed = false

    private val rotate = object : Runnable {
        override fun run() {
            recordings.forEach { it.stop() }
            recordings.clear()
            captures.forEach { (name, capture) -> record(name, capture) }
            handler.postDelayed(this, segmentMin * 60_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (started) return START_NOT_STICKY
        started = true
        segmentMin = getSharedPreferences("reglages", MODE_PRIVATE).getInt("duree", 20)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("dash", "Enregistrement", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "dash")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Dashcam en cours").setContentIntent(open).setOngoing(true).build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)

        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!destroyed) {
                provider = future.get()
                bind()
                rotate.run()
            }
        }, mainExecutor)
        return START_NOT_STICKY
    }

    private fun newCapture() = VideoCapture.withOutput(
        Recorder.Builder().setQualitySelector(QualitySelector.from(
            Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))).build())

    // API des deux cameras simultanees : experimentale dans CameraX, opt-in obligatoire.
    @OptIn(ExperimentalCameraProviderConfiguration::class)
    private fun bind() {
        val p = provider ?: return
        // 0 = les deux, 1 = route, 2 = habitacle
        val mode = getSharedPreferences("reglages", MODE_PRIVATE).getInt("camera", 0)
        fun single(name: String, selector: CameraSelector) {
            val capture = newCapture()
            p.bindToLifecycle(this, selector, capture)
            captures[name] = capture
        }
        if (mode == 1) return single("route", CameraSelector.DEFAULT_BACK_CAMERA)
        if (mode == 2) return single("habitacle", CameraSelector.DEFAULT_FRONT_CAMERA)
        val back = newCapture()
        val front = newCapture()
        try {
            fun config(s: CameraSelector, c: VideoCapture<Recorder>) =
                SingleCameraConfig(s, UseCaseGroup.Builder().addUseCase(c).build(), this)
            p.bindToLifecycle(listOf(
                config(CameraSelector.DEFAULT_BACK_CAMERA, back),
                config(CameraSelector.DEFAULT_FRONT_CAMERA, front)))
            captures["route"] = back
            captures["habitacle"] = front
        } catch (e: Exception) {
            p.unbindAll()
            single("route", CameraSelector.DEFAULT_BACK_CAMERA)
            Toast.makeText(this, "Double caméra non prise en charge : route seule", Toast.LENGTH_LONG).show()
        }
    }

    private fun record(name: String, capture: VideoCapture<Recorder>) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "dc_${name}_${System.currentTimeMillis()}")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Dashcam")
        }
        val output = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(values).build()
        recordings += capture.output.prepareRecording(this, output).start(mainExecutor) { event ->
            if (event is VideoRecordEvent.Finalize) purge(name)
        }
    }

    // Supprime les plus anciennes ; la vidéo en cours (en attente) n'est pas listée
    private fun purge(name: String) {
        val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        contentResolver.query(uri, arrayOf(MediaStore.Video.Media._ID),
            "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?", arrayOf("dc_${name}_%"),
            "${MediaStore.Video.Media.DISPLAY_NAME} DESC")?.use { c ->
            var i = 0
            while (c.moveToNext()) {
                if (i++ >= keep) contentResolver.delete(ContentUris.withAppendedId(uri, c.getLong(0)), null, null)
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacks(rotate)
        recordings.forEach { it.stop() }
        provider?.unbindAll()
        super.onDestroy()
    }
}
