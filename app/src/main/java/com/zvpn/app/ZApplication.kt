package com.zvpn.app

import android.app.Application
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.zvpn.app.data.ConfigRepository
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File

class ZApplication : Application() {

    lateinit var configRepository: ConfigRepository
        private set

    lateinit var geositeCnFile: File
        private set

    lateinit var geoipCnFile: File
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        configRepository = ConfigRepository(this)
        setupRuleSets()
        setupLibbox()
    }

    private fun setupRuleSets() {
        val rulesDir = File(filesDir, "rules").apply { mkdirs() }
        geositeCnFile = File(rulesDir, "geosite-cn.srs")
        geoipCnFile = File(rulesDir, "geoip-cn.srs")
        extractAssetIfNeeded("rules/geosite-cn.srs", geositeCnFile)
        extractAssetIfNeeded("rules/geoip-cn.srs", geoipCnFile)
    }

    private fun extractAssetIfNeeded(assetPath: String, target: File) {
        try {
            val expectedBytes = assets.open(assetPath).use { it.readBytes() }
            if (!target.exists() || target.length() != expectedBytes.size.toLong()) {
                target.writeBytes(expectedBytes)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract asset $assetPath", e)
        }
    }

    private fun setupLibbox() {
        val baseDir = filesDir.apply { mkdirs() }
        val workingDir = (getExternalFilesDir(null) ?: File(filesDir, "work")).apply { mkdirs() }
        val tempDir = cacheDir.apply { mkdirs() }

        val options = SetupOptions().apply {
            basePath = baseDir.path
            workingPath = workingDir.path
            tempPath = tempDir.path
            fixAndroidStack = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            logMaxLines = 500
            debug = BuildConfig.DEBUG
        }
        try {
            Libbox.setup(options)
        } catch (e: Exception) {
            Log.e(TAG, "Libbox.setup failed", e)
        }
    }

    companion object {
        private const val TAG = "ZApplication"

        lateinit var instance: ZApplication
            private set

        val connectivity: ConnectivityManager
            get() = instance.getSystemService(ConnectivityManager::class.java)

        val powerManager: PowerManager
            get() = instance.getSystemService(PowerManager::class.java)

        val notificationManager: NotificationManager
            get() = instance.getSystemService(NotificationManager::class.java)
    }
}
