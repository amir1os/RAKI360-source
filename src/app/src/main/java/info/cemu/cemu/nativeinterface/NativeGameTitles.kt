package info.cemu.cemu.nativeinterface

import androidx.annotation.Keep

// Trimmed copy of Cemu for Android's NativeGameTitles (MPL-2.0): per-title options only.
object NativeGameTitles {
    @JvmStatic
    external fun isLoadingSharedLibrariesForTitleEnabled(gameTitleId: Long): Boolean

    @JvmStatic
    external fun setLoadingSharedLibrariesForTitleEnabled(gameTitleId: Long, enabled: Boolean)

    object CPUMode {
        const val SINGLECOREINTERPRETER: Int = 0
        const val SINGLECORERECOMPILER: Int = 1
        const val MULTICORERECOMPILER: Int = 3
        const val AUTO: Int = 4
    }

    @JvmStatic
    external fun getCpuModeForTitle(gameTitleId: Long): Int

    @JvmStatic
    external fun setCpuModeForTitle(gameTitleId: Long, cpuMode: Int)

    val THREAD_QUANTUM_VALUES = listOf(20000, 45000, 60000, 80000, 100000)

    @JvmStatic
    external fun getThreadQuantumForTitle(gameTitleId: Long): Int

    @JvmStatic
    external fun setThreadQuantumForTitle(gameTitleId: Long, threadQuantum: Int)

    @JvmStatic
    external fun isShaderMultiplicationAccuracyForTitleEnabled(gameTitleId: Long): Boolean

    @JvmStatic
    external fun setShaderMultiplicationAccuracyForTitleEnabled(gameTitleId: Long, enabled: Boolean)

    @JvmStatic
    external fun titleHasShaderCacheFiles(gameTitleId: Long): Boolean

    @JvmStatic
    external fun removeShaderCacheFilesForTitle(gameTitleId: Long)

    @JvmStatic
    external fun getInstalledGamesTitleIds(): LongArray

    @JvmStatic
    external fun addTitleFromPath(path: String)

    // Referenced by the native library when a title is prepared; not used directly here.
    @JvmStatic
    external fun reloadGameTitles()
}
