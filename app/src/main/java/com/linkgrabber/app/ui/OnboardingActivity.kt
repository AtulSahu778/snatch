package com.linkgrabber.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.linkgrabber.app.R
import com.linkgrabber.app.data.AppPreferences
import com.linkgrabber.app.databinding.ActivityOnboardingBinding
import com.linkgrabber.app.engine.DownloadEngine
import kotlinx.coroutines.launch

/**
 * Screen 1: First-run onboarding requesting notification permission,
 * initializing yt-dlp in the background, and navigating to MainActivity.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private lateinit var prefs: AppPreferences

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        completeOnboarding()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdgeHelper.enable(this)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = AppPreferences(this)
        EdgeToEdgeHelper.applyTopAndBottomImeInsets(
            root = binding.onboardingRoot,
            topView = binding.onboardingScroll,
            bottomWrapper = binding.footerContainer
        )

        setupFooterLinks()

        lifecycleScope.launch {
            DownloadEngine.ensureInitialized(applicationContext)
        }

        binding.btnGetStarted.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                completeOnboarding()
            }
        }
    }

    private fun setupFooterLinks() {
        val raw = getString(R.string.onboarding_footer)
        val spannable = SpannableString(raw)

        val storagePhrase = "Configure storage"
        val storageStart = raw.indexOf(storagePhrase)
        if (storageStart >= 0) {
            val end = storageStart + storagePhrase.length
            spannable.setSpan(UnderlineSpan(), storageStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            spannable.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    AlertDialog.Builder(this@OnboardingActivity)
                        .setTitle("Storage Location")
                        .setMessage("Downloads are saved locally to Downloads/Snatch and indexed automatically in your Gallery.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }, storageStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        val enginePhrase = "update engine"
        val engineStart = raw.indexOf(enginePhrase)
        if (engineStart >= 0) {
            val end = engineStart + enginePhrase.length
            spannable.setSpan(UnderlineSpan(), engineStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            spannable.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    Toast.makeText(
                        this@OnboardingActivity,
                        "Engine ready (${DownloadEngine.getVersionName(this@OnboardingActivity)}). Nightly updates are available in Settings.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }, engineStart, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        binding.tvOnboardingFooter.text = spannable
        binding.tvOnboardingFooter.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun completeOnboarding() {
        prefs.isOnboardingDone = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
