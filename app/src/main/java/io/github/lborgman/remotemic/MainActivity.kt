package io.github.lborgman.remotemic

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

class MainActivity : Activity() {

    private companion object {
        const val DEFAULT_LABEL = "Default (system chooses)"
        val BUFFER_LABELS = listOf("Lowest delay (may crackle)", "Normal", "Safe (more delay)")
    }

    private lateinit var inputSpinner: Spinner
    private lateinit var outputSpinner: Spinner
    private lateinit var bufferSpinner: Spinner
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView

    private var inputs: List<AudioDeviceInfo> = emptyList()
    private var outputs: List<AudioDeviceInfo> = emptyList()

    private val prefs by lazy { getSharedPreferences("remotemic", MODE_PRIVATE) }
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshDevices()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(content: String, size: Float = 16f, bold: Boolean = false) =
        TextView(this).apply {
            text = content
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun spinner() = Spinner(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            "?"
        }

        inputSpinner = spinner()
        outputSpinner = spinner()
        bufferSpinner = spinner().apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, BUFFER_LABELS)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(prefs.getInt("buffer", 1).coerceIn(0, BUFFER_LABELS.size - 1))
        }

        startButton = Button(this).apply {
            this.text = "Start"
            setOnClickListener { onStartClicked() }
        }
        stopButton = Button(this).apply {
            this.text = "Stop"
            setOnClickListener {
                startService(Intent(this@MainActivity, MicService::class.java).setAction(MicService.ACTION_STOP))
            }
        }

        logView = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
        }
        logScroll = ScrollView(this).apply { addView(logView) }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(startButton)
            addView(stopButton)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(text("Remote Mic", 28f, bold = true))
            addView(text("version $version", 14f))
            addView(
                text(
                    "Plays the sound from an external microphone through your phone's audio output. " +
                        "It keeps running with the screen off or while you use other apps."
                )
            )
            addView(
                text(
                    "Connect the microphone, turn the volume down, press Start and allow microphone access. " +
                        "Then raise the volume slowly. Tap the external microphone to check that it is " +
                        "the one you hear."
                )
            )
            addView(text("Input", 14f, bold = true))
            addView(inputSpinner)
            addView(text("Output", 14f, bold = true))
            addView(outputSpinner)
            addView(text("Buffer", 14f, bold = true))
            addView(bufferSpinner)
            addView(buttons)
            addView(
                logScroll,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
        }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        Status.listener = { updateUi() }
        refreshDevices()
        updateUi()
    }

    override fun onStop() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        Status.listener = null
        super.onStop()
    }

    private fun fill(spinner: Spinner, labels: List<String>, wanted: String?, fallback: Int) {
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val index = labels.indexOf(wanted).takeIf { it >= 0 } ?: fallback
        spinner.setSelection(index)
    }

    private fun refreshDevices() {
        // Keep what is selected now, otherwise what was used last time
        val wantedInput = (inputSpinner.selectedItem as? String) ?: prefs.getString("input", null)
        val wantedOutput = (outputSpinner.selectedItem as? String) ?: prefs.getString("output", null)

        inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
        outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()

        val inputLabels = listOf(DEFAULT_LABEL) + inputs.map { Devices.label(it) }
        val outputLabels = listOf(DEFAULT_LABEL) + outputs.map { Devices.label(it) }

        // First time: prefer a USB input if there is one
        val usbIndex = inputLabels.indexOfFirst { it.startsWith("USB") }.takeIf { it >= 0 } ?: 0
        fill(inputSpinner, inputLabels, wantedInput, usbIndex)
        fill(outputSpinner, outputLabels, wantedOutput, 0)
    }

    private fun onStartClicked() {
        val missing = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

        if (missing.isEmpty()) startMic() else requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startMic()
        } else {
            Status.log("Microphone permission was not granted")
        }
    }

    private fun startMic() {
        val inputPos = inputSpinner.selectedItemPosition
        val outputPos = outputSpinner.selectedItemPosition
        val bufferMode = bufferSpinner.selectedItemPosition

        prefs.edit()
            .putString("input", inputSpinner.selectedItem as? String)
            .putString("output", outputSpinner.selectedItem as? String)
            .putInt("buffer", bufferMode)
            .apply()

        val intent = Intent(this, MicService::class.java)
            .setAction(MicService.ACTION_START)
            .putExtra(MicService.EXTRA_INPUT_ID, if (inputPos > 0) inputs[inputPos - 1].id else -1)
            .putExtra(MicService.EXTRA_OUTPUT_ID, if (outputPos > 0) outputs[outputPos - 1].id else -1)
            .putExtra(MicService.EXTRA_BUFFER, bufferMode)
        startForegroundService(intent)
    }

    private fun updateUi() {
        startButton.isEnabled = !Status.running
        stopButton.isEnabled = Status.running
        logView.text = Status.text()
        logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }
}
