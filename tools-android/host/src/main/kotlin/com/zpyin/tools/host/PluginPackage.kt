package com.zpyin.tools.host

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import androidx.core.graphics.drawable.toBitmap
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.security.MessageDigest

/** What the import needs to know about a package file. */
internal class PluginPackage(
    val packageName: String,
    val versionName: String,
    val metaData: Bundle,
    /** SHA-256 of each current signing certificate; the system verified the file's signature while reading it. */
    val signers: Set<String>,
    val label: () -> String,
    val description: () -> String,
    val icon: (sizePx: Int) -> Bitmap,
)

/** Reads packages through the system; tests replace it, since real signatures need a device. */
internal interface PackageReader {
    fun hostSigners(): Set<String>
    fun read(apk: File): PluginPackage?
}

internal class ApkReader(private val context: Context) : PackageReader {
    private val pm = context.packageManager

    override fun hostSigners(): Set<String> = signers(
        pm.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        ),
    )

    override fun read(apk: File): PluginPackage? {
        val flags = (PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_META_DATA).toLong()
        val info = pm.archiveInfo(apk.path, flags) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = apk.path
        app.publicSourceDir = apk.path
        val md = app.metaData ?: Bundle()
        return PluginPackage(
            packageName = info.packageName,
            versionName = info.versionName.orEmpty(),
            metaData = md,
            signers = signers(info),
            label = { app.loadLabel(pm).toString() },
            description = {
                // android:resource gives an Int; android:value gives a String.
                val res = md.getInt(PluginContract.META_DESCRIPTION, 0)
                val text = if (res != 0) runCatching { pm.getResourcesForApplication(app).getString(res) }.getOrNull()
                else md.getString(PluginContract.META_DESCRIPTION)
                text.orEmpty()
            },
            icon = { size -> app.loadIcon(pm).toBitmap(size, size) },
        )
    }

    private fun signers(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners.orEmpty().mapTo(HashSet()) {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHexString()
        }
}
