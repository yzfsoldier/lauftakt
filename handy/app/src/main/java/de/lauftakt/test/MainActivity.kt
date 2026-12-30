package de.lauftakt.test

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.lauftakt.test.history.RunRecord
import de.lauftakt.test.history.RunRepository
import de.lauftakt.test.ui.AppActions
import de.lauftakt.test.ui.AppState
import de.lauftakt.test.ui.LauftaktApp
import de.lauftakt.test.ui.LauftaktTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity(), AppActions {
    private lateinit var settings: Settings
    private lateinit var reader: StateReader
    private val runs by lazy { RunRepository(contentResolver) }
    private var history: List<RunRecord>? = null
    private var state by mutableStateOf(AppState())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        reader = StateReader(this, settings)
        refresh()
        enableEdgeToEdge()
        setContent { LauftaktTheme { LauftaktApp(state, this) } }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    refresh()
                    delay(500)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Nach einem Neustart des Handys genügt es, die App einmal zu öffnen.
        if (settings.autoStart() && !WatchService.alive()) {
            startService(WatchService.ACTION_STANDBY)
        }
    }

    override fun startOrStop() {
        if (WatchService.running) WatchService.stopByUser() else startService(WatchService.ACTION_START)
        refresh()
    }

    override fun toggleMute() {
        WatchService.setMuted(!WatchService.muted)
        refresh()
    }

    override fun changePace(steps: Int) {
        settings.changePace(5 * steps)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun changeCadence(steps: Int) {
        settings.changeCadence(steps)
        WatchService.applyPaceSettings()
        refresh()
    }

    override fun setVolume(value: Int) {
        settings.setVolume(value)
        WatchService.applyVolume()
        refresh()
    }

    override fun setSpeech(on: Boolean) {
        settings.setSpeech(on)
        refresh()
    }

    override fun setAutoStart(on: Boolean) {
        settings.setAutoStart(on)
        if (on) startService(WatchService.ACTION_STANDBY) else WatchService.leaveStandby()
        refresh()
    }

    override fun openBatterySettings() {
        startActivity(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    private fun startService(action: String) {
        startForegroundService(Intent(this, WatchService::class.java).setAction(action))
    }

    private fun refresh() {
        state = reader.read().copy(history = history)
    }

    override fun loadHistory() {
        // Die laufende Aufzeichnung erscheint erst, wenn sie fertig ist.
        val current = WatchService.fileName.substringAfterLast('/').takeIf { WatchService.running }
        lifecycleScope.launch {
            history = withContext(Dispatchers.IO) { runs.load(current) }
            refresh()
        }
    }
}
