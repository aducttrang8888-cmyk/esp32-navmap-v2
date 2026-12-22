package com.esp32.navmapv2

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView
    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var etDest: EditText
    private lateinit var rgBgMode: RadioGroup
    private lateinit var cbUseGMapNotif: CheckBox
    private lateinit var tvLeadLabel: TextView
    private lateinit var sbLead: SeekBar
    private lateinit var tvZoomLabel: TextView
    private lateinit var sbZoom: SeekBar

    private var pendingDemoMode = false
    private val prefs by lazy { getSharedPreferences("navmap_v2_prefs", MODE_PRIVATE) }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine) {
            launchService(pendingDemoMode)
        } else {
            Toast.makeText(this, "Can cap quyen Vi tri (GPS) de dan duong!", Toast.LENGTH_LONG).show()
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra(NavEngineService.EXTRA_STATUS_MSG) ?: return
            tvStatus.text = msg
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        etIp = findViewById(R.id.etIp)
        etPort = findViewById(R.id.etPort)
        etDest = findViewById(R.id.etDest)
        rgBgMode = findViewById(R.id.rgBgMode)
        cbUseGMapNotif = findViewById(R.id.cbUseGMapNotif)
        tvLeadLabel = findViewById(R.id.tvLeadLabel)
        sbLead = findViewById(R.id.sbLead)
        tvZoomLabel = findViewById(R.id.tvZoomLabel)
        sbZoom = findViewById(R.id.sbZoom)

        etIp.setText(prefs.getString("ip", "10.13.150.33"))
        etPort.setText(prefs.getInt("port", 5050).toString())
        etDest.setText(prefs.getString("dest", ""))
        val useTiles = prefs.getBoolean("use_tiles", true)
        rgBgMode.check(if (useTiles) R.id.rbDarkTiles else R.id.rbHudOnly)
        cbUseGMapNotif.isChecked = prefs.getBoolean("use_gmap_notif", false)

        val savedLeadProg = prefs.getInt("lead_prog", 10).coerceIn(0, 20)
        sbLead.progress = savedLeadProg
        updateLeadLabel(savedLeadProg)

        val savedZoomProg = prefs.getInt("zoom_prog", 1).coerceIn(0, 2)
        sbZoom.progress = savedZoomProg
        updateZoomLabel(savedZoomProg)

        sbLead.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = updateLeadLabel(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        sbZoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = updateZoomLabel(p)
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        findViewById<Button>(R.id.btnNotifPerm).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Vao Cai dat -> Quyen truy cap thong bao -> bat ESP32 NavMap V2", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<Button>(R.id.btnStart).setOnClickListener {
            requestAndStart(demo = false)
        }

        findViewById<Button>(R.id.btnDemo).setOnClickListener {
            requestAndStart(demo = true)
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            startService(Intent(this, NavEngineService::class.java).apply {
                action = NavEngineService.ACTION_STOP
            })
            tvStatus.text = "Trang thai: Da dung"
        }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!shared.isNullOrEmpty()) {
                etDest.setText(shared)
                tvStatus.text = "Da nhan diem den tu Google Maps! Bam BAT DAU."
            }
        }
    }

    private fun updateLeadLabel(progress: Int) {
        val sec = progress / 10f
        tvLeadLabel.text = String.format(Locale.US, "Bu tre GPS (khac phuc loi bao 50m): +%.1f giay", sec)
    }

    private fun updateZoomLabel(progress: Int) {
        val z = 16 + progress
        val desc = when (z) {
            16 -> "Rong"
            18 -> "Sat nga re"
            else -> "Vua cho xe may"
        }
        tvZoomLabel.text = "Muc Zoom ban do: $z ($desc)"
    }

    private fun requestAndStart(demo: Boolean) {
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull()
        if (ip.isEmpty() || port == null || port !in 1..65535) {
            Toast.makeText(this, "IP hoac Port khong hop le!", Toast.LENGTH_SHORT).show()
            return
        }
        savePrefs(ip, port)
        pendingDemoMode = demo

        val needed = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (needed.isNotEmpty()) {
            permLauncher.launch(needed.toTypedArray())
        } else {
            launchService(demo)
        }
    }

    private fun savePrefs(ip: String, port: Int) {
        prefs.edit()
            .putString("ip", ip)
            .putInt("port", port)
            .putString("dest", etDest.text.toString().trim())
            .putBoolean("use_tiles", rgBgMode.checkedRadioButtonId == R.id.rbDarkTiles)
            .putBoolean("use_gmap_notif", cbUseGMapNotif.isChecked)
            .putInt("lead_prog", sbLead.progress)
            .putInt("zoom_prog", sbZoom.progress)
            .apply()
    }

    private fun launchService(demo: Boolean) {
        val i = Intent(this, NavEngineService::class.java).apply {
            action = NavEngineService.ACTION_START
            putExtra(NavEngineService.EXTRA_IP, etIp.text.toString().trim())
            putExtra(NavEngineService.EXTRA_PORT, etPort.text.toString().trim().toIntOrNull() ?: 5050)
            putExtra(NavEngineService.EXTRA_DEST, etDest.text.toString().trim())
            putExtra(NavEngineService.EXTRA_USE_TILES, rgBgMode.checkedRadioButtonId == R.id.rbDarkTiles)
            putExtra(NavEngineService.EXTRA_USE_GMAP_NOTIF, cbUseGMapNotif.isChecked)
            putExtra(NavEngineService.EXTRA_LEAD_SEC, sbLead.progress / 10f)
            putExtra(NavEngineService.EXTRA_ZOOM, 16 + sbZoom.progress)
            putExtra(NavEngineService.EXTRA_DEMO, demo)
        }
        ContextCompat.startForegroundService(this, i)
        tvStatus.text = if (demo) "Dang khoi dong che do MO PHONG..." else "Dang khoi dong dan duong ngam..."
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            statusReceiver,
            IntentFilter(NavEngineService.ACTION_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (NavEngineService.isRunning) {
            tvStatus.text = NavEngineService.lastStatus
        }
    }

    override fun onStop() {
        super.onStop()
        try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
    }
}
