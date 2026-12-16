package com.yosra.vpn.engine.tor

import android.content.Context
import android.os.Build
import android.system.Os
import java.io.File
import java.util.zip.ZipFile

internal data class TorInstalledRuntime(
    val tor: File,
    val webtunnel: File,
    /** Present only when liblyrebird.so ships (obfs4/snowflake/meek_lite). */
    val lyrebird: File? = null,
    /** Present only when libconjure.so ships (conjure). */
    val conjure: File? = null,
) {
    val presentPluginBinaries: Set<String>
        get() = buildSet {
            if (webtunnel.isFile) add("libwebtunnel.so")
            if (lyrebird?.isFile == true) add("liblyrebird.so")
            if (conjure?.isFile == true) add("libconjure.so")
        }
}

/**
 * Prefer PackageManager-extracted JNI libs. App-copied files under filesDir cannot be
 * executed on Android 10+ (W^X); those copies are only a space-free fallback and must
 * still be launched through the system linker.
 */
internal object TorNativeRuntime {
    fun install(context: Context): TorInstalledRuntime {
        val binDir = File(context.filesDir, "tor/bin").apply { mkdirs() }
        return TorInstalledRuntime(
            tor = resolve(context, "libtor.so", File(binDir, "tor")),
            webtunnel = resolve(context, "libwebtunnel.so", File(binDir, "webtunnel")),
            lyrebird = resolveOptional(context, "liblyrebird.so", File(binDir, "lyrebird")),
            conjure = resolveOptional(context, "libconjure.so", File(binDir, "conjure")),
        )
    }

    /** Like [resolve] but null instead of an error when the binary is not bundled. */
    private fun resolveOptional(context: Context, nativeName: String, fallback: File): File? =
        runCatching { resolve(context, nativeName, fallback) }.getOrNull()

    private fun resolve(context: Context, nativeName: String, fallback: File): File {
        val native = File(context.applicationInfo.nativeLibraryDir, nativeName)
        if (native.isFile && native.length() > 0L && !native.absolutePath.any { it.isWhitespace() }) {
            return native
        }
        materialize(context, nativeName, native, fallback)
        return fallback
    }

    private fun materialize(context: Context, nativeName: String, source: File, destination: File) {
        if (source.isFile && source.length() > 0L) {
            source.copyTo(destination, overwrite = true)
        } else {
            extractFromApk(context, nativeName, destination)
        }
        destination.setReadable(true, false)
        destination.setExecutable(true, false)
        runCatching { Os.chmod(destination.absolutePath, MODE_0700) }
        check(destination.isFile && destination.length() > 0L) {
            "$nativeName could not be installed at ${destination.absolutePath}"
        }
        check(!destination.absolutePath.any { it.isWhitespace() }) {
            "Tor binary path cannot contain spaces: ${destination.absolutePath}"
        }
    }

    private fun extractFromApk(context: Context, nativeName: String, destination: File) {
        val abis = Build.SUPPORTED_ABIS
        val apks = buildList {
            add(File(context.applicationInfo.sourceDir))
            context.applicationInfo.splitSourceDirs.orEmpty().forEach { add(File(it)) }
        }.filter { it.isFile }
        for (apk in apks) {
            ZipFile(apk).use { zip ->
                val entry = abis.firstNotNullOfOrNull { abi ->
                    zip.getEntry("lib/$abi/$nativeName")
                } ?: return@use
                destination.outputStream().use { out ->
                    zip.getInputStream(entry).use { input -> input.copyTo(out) }
                }
            }
            if (destination.isFile && destination.length() > 0L) return
        }
        error("$nativeName is missing from ${context.applicationInfo.nativeLibraryDir} and APK (${abis.joinToString()})")
    }

    private const val MODE_0700 = 448
}
