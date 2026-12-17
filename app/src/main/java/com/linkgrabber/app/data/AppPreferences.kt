package com.linkgrabber.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight SharedPreferences wrapper for onboarding state, default format preset,
 * instant share mode, optional cookies path, and custom download subfolder.
 */
class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isOnboardingDone: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var defaultPreset: DownloadPreset
        get() = DownloadPreset.fromKey(prefs.getString(KEY_DEFAULT_PRESET, null))
        set(value) = prefs.edit().putString(KEY_DEFAULT_PRESET, value.key).apply()

    var isInstantShareMode: Boolean
        get() = prefs.getBoolean(KEY_INSTANT_SHARE, false)
        set(value) = prefs.edit().putBoolean(KEY_INSTANT_SHARE, value).apply()

    var cookiesFilePath: String?
        get() = prefs.getString(KEY_COOKIES_PATH, null)
        set(value) = prefs.edit().putString(KEY_COOKIES_PATH, value).apply()

    var customSubfolder: String?
        get() = prefs.getString(KEY_SUBFOLDER, null)
        set(value) = prefs.edit().putString(KEY_SUBFOLDER, value?.takeIf { it.isNotBlank() }).apply()

    var isClipboardAutoDetect: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD_AUTO_DETECT, true)
        set(value) = prefs.edit().putBoolean(KEY_CLIPBOARD_AUTO_DETECT, value).apply()

    var isWifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()

    var customTreeUri: String?
        get() = prefs.getString(KEY_TREE_URI, null)
        set(value) = prefs.edit().putString(KEY_TREE_URI, value?.takeIf { it.isNotBlank() }).apply()

    var customTreeLabel: String?
        get() = prefs.getString(KEY_TREE_LABEL, null)
        set(value) = prefs.edit().putString(KEY_TREE_LABEL, value?.takeIf { it.isNotBlank() }).apply()

    var githubRepo: String
        get() = prefs.getString(KEY_GITHUB_REPO, DEFAULT_GITHUB_REPO) ?: DEFAULT_GITHUB_REPO
        set(value) = prefs.edit().putString(
            KEY_GITHUB_REPO,
            value.trim().ifBlank { DEFAULT_GITHUB_REPO }
        ).apply()

    companion object {
        private const val PREFS_NAME = "linkgrabber_prefs"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_DEFAULT_PRESET = "default_preset"
        private const val KEY_INSTANT_SHARE = "instant_share"
        private const val KEY_COOKIES_PATH = "cookies_path"
        private const val KEY_SUBFOLDER = "custom_subfolder"
        private const val KEY_CLIPBOARD_AUTO_DETECT = "clipboard_auto_detect"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_TREE_URI = "custom_tree_uri"
        private const val KEY_TREE_LABEL = "custom_tree_label"
        private const val KEY_GITHUB_REPO = "github_repo"
        const val DEFAULT_GITHUB_REPO = "AtulSahu778/snatch"
    }
}
