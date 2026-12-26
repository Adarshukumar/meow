package com.swiftweb.browser.ui

import android.os.Bundle
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.swiftweb.browser.R
import com.swiftweb.browser.data.AdBlocker
import com.swiftweb.browser.data.Prefs
import com.swiftweb.browser.util.FilterSync
import com.swiftweb.browser.util.toast

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val prefs = Prefs(this)
        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setTitle(R.string.settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        val swAdblock = findViewById<SwitchMaterial>(R.id.swAdblock)
        val swTracker = findViewById<SwitchMaterial>(R.id.swTracker)
        val swPopup = findViewById<SwitchMaterial>(R.id.swPopup)
        val swWebrtc = findViewById<SwitchMaterial>(R.id.swWebrtc)
        val swNoImages = findViewById<SwitchMaterial>(R.id.swNoImages)
        val swNight = findViewById<SwitchMaterial>(R.id.swNight)
        val swDesktop = findViewById<SwitchMaterial>(R.id.swDesktop)
        val engines = findViewById<MaterialButtonToggleGroup>(R.id.searchEngineGroup)
        val homepage = findViewById<TextInputEditText>(R.id.homepageInput)
        val filters = findViewById<TextInputEditText>(R.id.filtersInput)
        val fontSeek = findViewById<SeekBar>(R.id.fontScaleSeek)

        swAdblock.isChecked = prefs.adblock
        swTracker.isChecked = prefs.trackerBlock
        swPopup.isChecked = prefs.popupBlock
        swWebrtc.isChecked = prefs.webrtc
        swNoImages.isChecked = prefs.noImages
        swNight.isChecked = prefs.nightMode
        swDesktop.isChecked = prefs.desktopMode

        engines.isSingleSelection = true
        engines.check(
            when (prefs.searchEngine) {
                "ddg" -> R.id.se_ddg
                "bing" -> R.id.se_bing
                else -> R.id.se_google
            }
        )

        homepage.setText(prefs.homepage)
        filters.setText(prefs.filterUrls)

        // Progress 0..150 maps to text zoom 50%..200%.
        fontSeek.max = 150
        fontSeek.progress = prefs.fontScale - 50

        findViewById<MaterialButton>(R.id.saveSettingsBtn).setOnClickListener {
            prefs.adblock = swAdblock.isChecked
            prefs.trackerBlock = swTracker.isChecked
            prefs.popupBlock = swPopup.isChecked
            prefs.webrtc = swWebrtc.isChecked
            prefs.noImages = swNoImages.isChecked
            prefs.nightMode = swNight.isChecked
            prefs.desktopMode = swDesktop.isChecked
            prefs.searchEngine = when (engines.checkedButtonId) {
                R.id.se_ddg -> "ddg"
                R.id.se_bing -> "bing"
                else -> "google"
            }
            prefs.homepage = homepage.text.toString().trim().ifBlank { Prefs.DEFAULT_HOME }
            prefs.fontScale = fontSeek.progress + 50

            val urlsText = filters.text.toString().trim()
            prefs.filterUrls = urlsText
            val urls = urlsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (urls.isEmpty()) {
                prefs.filterCache = ""
                AdBlocker.load("")
            } else {
                FilterSync.refresh(this, urls) { message -> applicationContext.toast(message) }
            }
            applicationContext.toast(getString(R.string.settings_saved))
            finish()
        }
    }
}
