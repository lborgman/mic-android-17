package io.github.lborgman.remotemic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process

/**
 * Foreground service (type microphone) that copies the chosen input to the chosen output.
 * Running as a foreground service lets it keep going with the screen off or in the background.
 */
class MicService : Service() {

    companion object {
        const val ACTION_START = "io.github.lborgman.remotemic.START"
        const val ACTION_STOP = "io.github.lborgman.remotemic.STOP"
        const val EXTRA_INPUT_ID = "input_id"
        const val EXTRA_OUTPUT_ID = "output_id"
        const val EXTRA_BUFFER = "buffer"

        private const val CHANNEL_ID = "remote_mic"
        private const val NOTIFICATION_ID = 1
        private const val WAKE_LOCK_TIMEOUT_MS = 12L * 60 * 60 * 1000
    }

    @Volatile
    private var stopRequested = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            goForeground()
            stopWorker()
            startWorker(
                intent.getIntExtra(EXTRA_INPUT_ID, -1),
                intent.getIntExtra(EXTRA_OUTPUT_ID, -1),
                intent.getIntExtra(EXTRA_BUFFER, 1)
            )
        } else {
            stopWorker()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopWorker()
        super.onDestroy()
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Remote Mic", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MicService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Remote Mic")
            .setContentText("Playing the microphone through the phone")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification), "Stop", stop
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            // It records and plays audio, so it declares both types
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startWorker(inputId: Int, outputId: Int, bufferMode: Int) {
        stopRequested = false
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "remotemic:audio").also {
            it.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
        worker = Thread({ audioLoop(inputId, outputId, bufferMode) }, "remote-mic-audio").also {
            it.start()
        }
    }

    private fun stopWorker() {
        stopRequested = true
        worker?.join(2000)
        worker = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun chunkFor(bufferMode: Int, burst: Int, rate: Int): Int = when (bufferMode) {
        0 -> burst                       // as small as the hardware allows
        2 -> maxOf(burst, rate / 50)     // about 20 ms
        else -> maxOf(burst, rate / 100) // about 10 ms
    }

    private fun createRecord(rate: Int, chunk: Int): AudioRecord? {
        val minBytes = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return null
        return try {
            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBytes, chunk * 2 * 2))
                .build()
            if (record.state == AudioRecord.STATE_INITIALIZED) record else {
                record.release()
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun createTrack(rate: Int, chunk: Int): AudioTrack {
        val minBytes = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBytes, chunk * 2 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        track.setBufferSizeInFrames(chunk * 2)
        return track
    }

    private fun name(device: AudioDeviceInfo?): String =
        if (device == null) "unknown" else Devices.label(device)

    private fun audioLoop(inputId: Int, outputId: Int, bufferMode: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val audio = getSystemService(AudioManager::class.java)
        val nativeRate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
        val burst = audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 192

        var record: AudioRecord? = null
        var track: AudioTrack? = null
        try {
            val inputDevice = if (inputId >= 0) {
                audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == inputId }
            } else null
            val outputDevice = if (outputId >= 0) {
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == outputId }
            } else null
            if (inputId >= 0 && inputDevice == null) Status.log("Chosen input not found, using the default input")
            if (outputId >= 0 && outputDevice == null) Status.log("Chosen output not found, using the default output")

            var rate = 0
            var chunk = 0
            for (candidate in listOf(nativeRate, 48000, 44100, 16000).distinct()) {
                val candidateChunk = chunkFor(bufferMode, burst, candidate)
                val created = createRecord(candidate, candidateChunk)
                if (created != null) {
                    record = created
                    rate = candidate
                    chunk = candidateChunk
                    break
                }
            }
            if (record == null) {
                Status.log("Could not open the microphone input (is another app using it?)")
                return
            }
            inputDevice?.let { record.setPreferredDevice(it) }

            track = createTrack(rate, chunk)
            outputDevice?.let { track.setPreferredDevice(it) }

            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Status.log("The microphone did not start recording")
                return
            }
            track.play()
            Status.setRunning(true)

            val ms = 1000.0 * chunk / rate
            Status.log(
                "Started: $rate Hz, chunk $chunk frames (%.1f ms), output buffer %d frames"
                    .format(ms, track.bufferSizeInFrames)
            )

            val buffer = ShortArray(chunk)
            var loops = 0
            var lastUnderruns = 0
            while (!stopRequested) {
                val read = record.read(buffer, 0, chunk)
                if (read < 0) {
                    Status.log("Microphone read error $read")
                    break
                }
                if (read > 0) track.write(buffer, 0, read)

                loops++
                if (loops == 50) {
                    Status.log("Input: ${name(record.routedDevice)}")
                    Status.log("Output: ${name(track.routedDevice)}")
                }
                if (loops % 200 == 0) {
                    val underruns = track.underrunCount
                    if (underruns > lastUnderruns) {
                        Status.log("Output underruns: ${underruns - lastUnderruns} (try a larger buffer)")
                        lastUnderruns = underruns
                    }
                }
            }
        } catch (e: Throwable) {
            Status.log("Error: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try { record?.stop() } catch (e: Exception) { /* already stopped */ }
            record?.release()
            try { track?.stop() } catch (e: Exception) { /* already stopped */ }
            track?.release()
            Status.setRunning(false)
            Status.log("Stopped")
            if (!stopRequested) stopSelf()
        }
    }
}
