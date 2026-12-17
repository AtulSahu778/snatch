package com.linkgrabber.app.ui

import android.app.Dialog
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.linkgrabber.app.BuildConfig
import com.linkgrabber.app.data.AppPreferences
import com.linkgrabber.app.databinding.DialogAppUpdatesBinding
import com.linkgrabber.app.databinding.ItemAppReleaseBinding
import com.linkgrabber.app.engine.AppReleaseInfo
import com.linkgrabber.app.engine.AppUpdater
import com.linkgrabber.app.engine.UrlExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Centered, minimal Material 3 popup dialog for checking app updates, downloading/installing
 * newer releases, and saving previous APK versions.
 */
object AppUpdateUiHelper {

    fun checkSilently(
        scope: CoroutineScope,
        badgeView: TextView,
        actionButton: TextView
    ) {
        scope.launch {
            val latest = runCatching {
                AppUpdater.fetchReleases(AppPreferences.DEFAULT_GITHUB_REPO).firstOrNull()
            }.getOrNull() ?: return@launch
            if (AppUpdater.compareVersions(latest.versionName, BuildConfig.VERSION_NAME) > 0) {
                badgeView.text = "New ${latest.tagName}"
                badgeView.visibility = View.VISIBLE
                actionButton.text = "Update to ${latest.tagName}"
            }
        }
    }

    fun openUpdatesDialog(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        expandPrevious: Boolean = false
    ) {
        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
        }
        val b = DialogAppUpdatesBinding.inflate(LayoutInflater.from(activity))
        dialog.setContentView(b.root)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.CENTER)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        b.tvCurrentVersionPill.text = "v${BuildConfig.VERSION_NAME}"
        b.btnDialogClose.setOnClickListener { dialog.dismiss() }
        dialog.show()

        fetchAndRender(activity, scope, dialog, b, expandPrevious)
    }

    private fun fetchAndRender(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        dialog: Dialog,
        b: DialogAppUpdatesBinding,
        expandPrevious: Boolean
    ) {
        b.tvDialogTitle.text = "App Updates"
        b.tvStatusHeadline.text = "Checking for updates…"
        b.tvStatusDetail.visibility = View.GONE
        b.primaryActionsRow.visibility = View.GONE
        b.previousSection.visibility = View.GONE
        b.updateProgress.visibility = View.VISIBLE
        b.updateProgress.isIndeterminate = true

        scope.launch {
            val result = runCatching { AppUpdater.fetchReleases(AppPreferences.DEFAULT_GITHUB_REPO) }
            if (!dialog.isShowing) return@launch

            b.updateProgress.visibility = View.GONE
            result.onSuccess { releases ->
                if (releases.isEmpty()) {
                    b.tvStatusHeadline.text = "No updates available yet"
                    b.tvStatusDetail.text = "You're running the latest build (v${BuildConfig.VERSION_NAME})."
                    b.tvStatusDetail.visibility = View.VISIBLE
                    b.primaryActionsRow.visibility = View.VISIBLE
                    b.btnPrimaryAction.text = "Done"
                    b.btnPrimaryAction.setOnClickListener { dialog.dismiss() }
                    b.btnTogglePrevious.visibility = View.GONE
                    return@onSuccess
                }

                val latest = releases.first()
                val cmp = AppUpdater.compareVersions(latest.versionName, BuildConfig.VERSION_NAME)
                val previousReleases = releases.filter {
                    AppUpdater.compareVersions(it.versionName, BuildConfig.VERSION_NAME) <= 0
                }

                if (cmp > 0) {
                    val size = if (latest.apkSizeBytes > 0L) " • ${UrlExtractor.formatBytes(latest.apkSizeBytes)}" else ""
                    b.tvDialogTitle.text = "Update Available"
                    b.tvStatusHeadline.text = "${latest.tagName}$size"
                    b.tvStatusDetail.text = latest.releaseNotes.ifBlank { "A newer version of Snatch is ready to install." }
                    b.tvStatusDetail.visibility = View.VISIBLE
                    b.primaryActionsRow.visibility = View.VISIBLE
                    b.btnPrimaryAction.text = "Update Now"
                    b.btnPrimaryAction.setOnClickListener {
                        downloadIntoDialog(activity, scope, b, latest, installAfter = true)
                    }
                } else {
                    b.tvDialogTitle.text = "App Updates"
                    b.tvStatusHeadline.text = "You're up to date"
                    b.tvStatusDetail.text = "Snatch v${BuildConfig.VERSION_NAME} is the latest version."
                    b.tvStatusDetail.visibility = View.VISIBLE
                    b.primaryActionsRow.visibility = View.VISIBLE
                    b.btnPrimaryAction.text = "Check Again"
                    b.btnPrimaryAction.setOnClickListener {
                        fetchAndRender(activity, scope, dialog, b, expandPrevious = false)
                    }
                }

                if (previousReleases.isNotEmpty()) {
                    b.btnTogglePrevious.visibility = View.VISIBLE
                    renderPreviousList(activity, scope, b, previousReleases)
                    b.previousSection.visibility = if (expandPrevious) View.VISIBLE else View.GONE
                    b.btnTogglePrevious.text = if (expandPrevious) "Hide" else "Versions"
                    b.btnTogglePrevious.setOnClickListener {
                        val show = b.previousSection.visibility != View.VISIBLE
                        b.previousSection.visibility = if (show) View.VISIBLE else View.GONE
                        b.btnTogglePrevious.text = if (show) "Hide" else "Versions"
                    }
                } else {
                    b.btnTogglePrevious.visibility = View.GONE
                }
            }.onFailure { err ->
                b.tvStatusHeadline.text = "Couldn't check for updates"
                b.tvStatusDetail.text = err.message ?: "Please check your internet connection."
                b.tvStatusDetail.visibility = View.VISIBLE
                b.primaryActionsRow.visibility = View.VISIBLE
                b.btnPrimaryAction.text = "Try Again"
                b.btnPrimaryAction.setOnClickListener {
                    fetchAndRender(activity, scope, dialog, b, expandPrevious)
                }
                b.btnTogglePrevious.visibility = View.GONE
            }
        }
    }

    private fun renderPreviousList(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        b: DialogAppUpdatesBinding,
        releases: List<AppReleaseInfo>
    ) {
        b.tvPreviousHeader.text = "Available Versions"
        val maxScrollPx = (200 * activity.resources.displayMetrics.density).toInt()
        b.releasesScroll.post {
            if (b.releasesScroll.height > maxScrollPx) {
                b.releasesScroll.layoutParams = b.releasesScroll.layoutParams.apply {
                    height = maxScrollPx
                }
            }
        }

        b.releasesContainer.removeAllViews()
        val inflater = LayoutInflater.from(activity)
        for (release in releases) {
            val item = ItemAppReleaseBinding.inflate(inflater, b.releasesContainer, false)
            val isCurrent = AppUpdater.compareVersions(release.versionName, BuildConfig.VERSION_NAME) == 0
            item.tvReleaseTitle.text = if (isCurrent) "${release.tagName} (Current)" else release.tagName
            val size = if (release.apkSizeBytes > 0L) UrlExtractor.formatBytes(release.apkSizeBytes) else "APK"
            item.tvReleaseMeta.text = listOfNotNull(
                release.publishedAt.takeIf { it.isNotBlank() },
                size
            ).joinToString(" • ")

            item.btnReleaseDownload.text = if (isCurrent) "Save APK" else "Download"
            item.btnReleaseDownload.setOnClickListener {
                downloadIntoDialog(activity, scope, b, release, installAfter = false)
            }
            b.releasesContainer.addView(item.root)
        }
    }

    private fun downloadIntoDialog(
        activity: AppCompatActivity,
        scope: CoroutineScope,
        b: DialogAppUpdatesBinding,
        release: AppReleaseInfo,
        installAfter: Boolean
    ) {
        b.tvStatusHeadline.text = "Downloading ${release.tagName}…"
        b.tvStatusDetail.text = release.apkName
        b.tvStatusDetail.visibility = View.VISIBLE
        b.primaryActionsRow.visibility = View.GONE
        b.previousSection.visibility = View.GONE
        b.updateProgress.visibility = View.VISIBLE
        b.updateProgress.isIndeterminate = false
        b.updateProgress.setProgressCompat(0, false)

        scope.launch {
            val result = runCatching {
                val apkFile = AppUpdater.downloadApkToCache(activity, release) { pct ->
                    activity.runOnUiThread {
                        b.updateProgress.setProgressCompat(pct, true)
                        b.tvStatusHeadline.text = "Downloading ${release.tagName}… $pct%"
                    }
                }
                val saved = if (!installAfter) {
                    AppUpdater.saveApkToDownloads(activity, apkFile, release)
                } else null
                apkFile to saved
            }

            b.updateProgress.visibility = View.GONE
            result.onSuccess { (apkFile, saved) ->
                if (installAfter) {
                    b.tvStatusHeadline.text = "Ready to install ${release.tagName}"
                    b.tvStatusDetail.text = "Tap Install if the Android prompt doesn't open automatically."
                    b.primaryActionsRow.visibility = View.VISIBLE
                    b.btnTogglePrevious.visibility = View.GONE
                    b.btnPrimaryAction.text = "Install"
                    b.btnPrimaryAction.setOnClickListener { promptOrLaunchInstall(activity, apkFile) }
                    promptOrLaunchInstall(activity, apkFile)
                } else if (saved != null) {
                    b.tvStatusHeadline.text = "Downloaded ${release.tagName}"
                    b.tvStatusDetail.text = "Saved to Downloads/Snatch/Updates.\nFor older versions, uninstall the current app before installing."
                    b.primaryActionsRow.visibility = View.VISIBLE
                    b.btnTogglePrevious.visibility = View.GONE
                    b.btnPrimaryAction.text = "Open APK"
                    b.btnPrimaryAction.setOnClickListener {
                        DuplicateCheckHelper.openMedia(
                            activity,
                            saved.uriString,
                            "application/vnd.android.package-archive"
                        )
                    }
                }
            }.onFailure { err ->
                b.tvStatusHeadline.text = "Download failed"
                b.tvStatusDetail.text = err.message ?: "Unable to download APK."
                b.primaryActionsRow.visibility = View.VISIBLE
                b.btnTogglePrevious.visibility = View.GONE
                b.btnPrimaryAction.text = "Try Again"
                b.btnPrimaryAction.setOnClickListener {
                    downloadIntoDialog(activity, scope, b, release, installAfter)
                }
            }
        }
    }

    private fun promptOrLaunchInstall(activity: AppCompatActivity, apkFile: File) {
        if (!AppUpdater.canRequestPackageInstalls(activity)) {
            AlertDialog.Builder(activity)
                .setTitle("Allow app installs")
                .setMessage("Enable \"Allow from this source\" for Snatch, then tap Install again.")
                .setPositiveButton("Open Settings") { _, _ ->
                    runCatching { activity.startActivity(AppUpdater.buildInstallSettingsIntent(activity)) }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        runCatching { AppUpdater.launchApkInstall(activity, apkFile) }
            .onFailure { err ->
                Toast.makeText(activity, "Could not start installer: ${err.message}", Toast.LENGTH_LONG).show()
            }
    }
}
