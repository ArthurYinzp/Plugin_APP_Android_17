package com.zpyin.tools.host

import android.graphics.Bitmap
import android.os.Bundle
import com.zpyin.tools.sdk.PluginContract
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Stands in for the system's package parser: the "package" is a zip with a properties entry. */
internal class FakePackages(private val host: Set<String> = setOf("release-key")) : PackageReader {
    override fun hostSigners() = host

    override fun read(apk: File): PluginPackage? {
        val p = java.util.Properties()
        runCatching {
            java.util.zip.ZipFile(apk).use { z -> z.getInputStream(z.getEntry("fake")).use(p::load) }
        }.getOrElse { return null }
        val md = Bundle().apply {
            putInt(PluginContract.META_API, p.getProperty("api").toInt())
            p.getProperty("entry")?.let { putString(PluginContract.META_ENTRY, it) }
            p.getProperty("id")?.let { putString(PluginContract.META_ID, it) }
            p.getProperty("libs")?.let { putString(PluginContract.META_LIBS, it) }
        }
        return PluginPackage(
            packageName = p.getProperty("package"),
            versionName = p.getProperty("version"),
            metaData = md,
            signers = p.getProperty("signers").split(',').filter { it.isNotEmpty() }.toSet(),
            label = { p.getProperty("label") },
            description = { "desc" },
            icon = { size -> Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888) },
        )
    }
}

internal fun fakePackage(
    file: File,
    id: String = "demo",
    version: String = "1.0.0",
    api: Int = 1,
    entry: String? = ".Demo",
    packageName: String = "com.zpyin.tools.plugin.$id",
    signers: String = "release-key",
    libs: String? = null,
): File {
    val p = java.util.Properties()
    p["package"] = packageName; p["id"] = id; p["version"] = version; p["api"] = "$api"
    p["label"] = id.replaceFirstChar(Char::uppercase); p["signers"] = signers
    entry?.let { p["entry"] = it }
    libs?.let { p["libs"] = it }
    ZipOutputStream(file.outputStream()).use { z ->
        z.putNextEntry(ZipEntry("fake")); p.store(z, null); z.closeEntry()
        z.putNextEntry(ZipEntry("lib/arm64-v8a/libdemo.so")); z.write(1); z.closeEntry()
    }
    return file
}
