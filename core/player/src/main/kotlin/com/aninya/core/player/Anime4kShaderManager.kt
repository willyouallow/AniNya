package com.aninya.core.player

import android.content.Context
import android.util.Log
import com.aninya.core.model.Anime4kPreset
import java.io.File

/**
 * Управляет встроенными GLSL-шейдерами Anime4K v4 (MIT License, bloc97).
 * Лениво распаковывает файлы из assets/shaders/ во внутреннюю директорию приложения,
 * чтобы libmpv мог загружать их по абсолютному пути через change-list glsl-shaders.
 */
class Anime4kShaderManager(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val shaderDir = File(appContext.filesDir, "shaders")

    @Volatile
    private var extracted = false

    fun shaderPathsFor(preset: Anime4kPreset): List<String> {
        val filenames = shaderFilesFor(preset)
        if (filenames.isEmpty()) return emptyList()
        ensureExtracted()
        return filenames.mapNotNull { name ->
            val file = File(shaderDir, name)
            if (file.exists() && file.length() > 0L) file.absolutePath else null
        }
    }

    fun shaderChainArgument(preset: Anime4kPreset): String =
        shaderPathsFor(preset).joinToString(separator = File.pathSeparator)

    fun ensureExtracted() {
        val versionFile = File(shaderDir, VERSION_FILE)
        if (extracted && shaderDir.exists() && versionFile.exists()) return
        synchronized(this) {
            if (extracted && shaderDir.exists() && versionFile.exists()) return
            runCatching {
                if (!shaderDir.exists()) shaderDir.mkdirs()
                val installedVersion = runCatching { versionFile.readText().trim().toIntOrNull() }.getOrNull()
                val forceRefresh = installedVersion != SHADER_BUNDLE_VERSION
                val assets = appContext.assets.list(ASSETS_DIR).orEmpty()
                for (name in assets) {
                    if (!name.endsWith(".glsl")) continue
                    val target = File(shaderDir, name)
                    if (forceRefresh || !target.exists() || target.length() == 0L) {
                        val tmp = File(shaderDir, "$name.tmp")
                        appContext.assets.open("$ASSETS_DIR/$name").use { input ->
                            tmp.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (target.exists()) target.delete()
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                }
                versionFile.writeText(SHADER_BUNDLE_VERSION.toString())
                extracted = true
            }.onFailure { err ->
                Log.e(TAG, "Failed to extract Anime4K GLSL shaders", err)
            }
        }
    }

    companion object {
        private const val TAG = "Anime4kShaders"
        private const val ASSETS_DIR = "shaders"
        private const val VERSION_FILE = ".bundle_version"
        private const val SHADER_BUNDLE_VERSION = 1

        private const val CLAMP = "Anime4K_Clamp_Highlights.glsl"
        private const val RESTORE_S = "Anime4K_Restore_CNN_S.glsl"
        private const val RESTORE_M = "Anime4K_Restore_CNN_M.glsl"
        private const val UPSCALE_M = "Anime4K_Upscale_CNN_x2_M.glsl"
        private const val UPSCALE_S = "Anime4K_Upscale_CNN_x2_S.glsl"
        private const val DOWNSCALE_2 = "Anime4K_AutoDownscalePre_x2.glsl"
        private const val DOWNSCALE_4 = "Anime4K_AutoDownscalePre_x4.glsl"

        internal fun shaderFilesFor(preset: Anime4kPreset): List<String> = when (preset) {
            Anime4kPreset.OFF -> emptyList()
            // Быстрый пресет: лёгкое восстановление линий и защита от клиппинга светов
            Anime4kPreset.FAST -> listOf(CLAMP, RESTORE_S)
            // Mode A (Сбалансированный): чёткие контуры + 2x апскейл
            Anime4kPreset.BALANCED -> listOf(
                CLAMP,
                RESTORE_M,
                UPSCALE_M,
                DOWNSCALE_2,
                DOWNSCALE_4,
                UPSCALE_S,
            )
            // Mode A+A (Максимальный): двойное восстановление + апскейл для флагманов
            Anime4kPreset.HIGH -> listOf(
                CLAMP,
                RESTORE_M,
                UPSCALE_M,
                RESTORE_M,
                DOWNSCALE_2,
                DOWNSCALE_4,
                UPSCALE_S,
            )
        }
    }
}
