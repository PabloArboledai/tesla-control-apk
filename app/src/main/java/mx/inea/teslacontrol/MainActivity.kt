package mx.inea.teslacontrol

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var prevState: DevGate.State? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40)
        }
        status = TextView(this).apply { textSize = 16f }
        root.addView(status)
        fun btn(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label; textSize = 18f
                setPadding(20, 36, 20, 36)
                setOnClickListener { try { action() } catch (e: Exception) { toast(e.message ?: "error") }; refresh() }
            })
        }
        btn("1. Iniciar espejo para Tesla") {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }
        btn("2. Accesibilidad (gestos)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btn("3. Apagar dev options y abrir Rappi") {
            prevState = if (DevGate.hasGrant(this)) DevGate.openRappiClean(this)
            else {
                val launch = packageManager.getLaunchIntentForPackage(DevGate.RAPPI_PACKAGE)
                    ?: error("Soy Rappi no instalado")
                startActivity(launch); null
            }
        }
        btn("4. Restaurar dev options") {
            val prev = prevState ?: error("Nada que restaurar en esta sesion")
            DevGate.restore(this, prev); prevState = null
        }
        btn("Detener espejo") { stopService(Intent(this, MirrorService::class.java)) }
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val dev = DevGate.read(this)
        val urls = MirrorService.localUrls(this)
        status.text = buildString {
            appendLine("Tesla Control - vivo / Rappi")
            appendLine()
            appendLine("Dev options: dev=${dev.dev} adb=${dev.adb} wifi=${dev.adbWifi}")
            appendLine("Grant WRITE_SECURE_SETTINGS: ${if (DevGate.hasGrant(this@MainActivity)) "SI" else "NO (grant unico por ADB)"}")
            appendLine("Accesibilidad activa: ${if (ControlAccessibilityService.instance != null) "SI" else "NO"}")
            appendLine()
            appendLine("URL para el navegador del Tesla (hotspot de este telefono):")
            if (urls.isEmpty()) appendLine("(sin IP todavia: enciende Wi-Fi u hotspot)")
            else urls.forEach { appendLine(it) }
            appendLine()
            appendLine("Token incluido en la URL. No compartir fuera del carro.")
        }
    }

    @Deprecated("startActivityForResult clasico, suficiente aqui")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            val intent = Intent(this, MirrorService::class.java)
                .putExtra(MirrorService.EXTRA_RESULT, resultCode)
                .putExtra(MirrorService.EXTRA_DATA, data)
            startForegroundService(intent)
            toast("Espejo iniciado: abre la URL en el Tesla")
        } else if (requestCode == REQ_CAPTURE) toast("Captura cancelada")
        refresh()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object { private const val REQ_CAPTURE = 41 }
}
