package fr.perso.dashcam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val prefs = getSharedPreferences("reglages", MODE_PRIVATE)
        val label = TextView(this).apply { gravity = Gravity.CENTER; textSize = 18f }
        fun show(min: Int) { label.text = "Durée d’une vidéo : $min min" }
        val slider = SeekBar(this).apply { min = 10; max = 60; progress = prefs.getInt("duree", 20) }
        show(slider.progress)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                show(value)
                prefs.edit().putInt("duree", value).apply()
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        val choice = RadioGroup(this)
        listOf("Les deux caméras", "Route seule", "Habitacle seul").forEachIndexed { i, name ->
            choice.addView(RadioButton(this).apply { id = i + 1; text = name })
        }
        choice.check(prefs.getInt("camera", 0) + 1)
        choice.setOnCheckedChangeListener { _, id -> prefs.edit().putInt("camera", id - 1).apply() }
        layout.addView(choice)
        layout.addView(label)
        layout.addView(slider)
        layout.addView(Button(this).apply { text = "Démarrer"; setOnClickListener { start() } })
        layout.addView(Button(this).apply {
            text = "Arrêter"
            setOnClickListener { stopService(Intent(this@MainActivity, DashService::class.java)) }
        })
        setContentView(layout)
        requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startForegroundService(Intent(this, DashService::class.java))
            moveTaskToBack(true)  // libère l’écran pour les autres applications
        }
    }
}
