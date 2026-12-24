package com.harsh.peakbud.data.regions

/** Data-layer progress has no display language. Android presentation owns the copy. */
enum class InstallStage { DOWNLOAD, CHECK_TERRAIN, REUSE_TERRAIN, PREPARE, SAVE, CHECK_FILES }
data class InstallProgress(val stage: InstallStage, val name: String = "", val current: Int = 0, val total: Int = 0,
                           val receivedBytes: Long = 0, val downloadBytes: Long = 0) {
    /** How much of the whole download is here, 0 to 1, counting every file alike; null while nothing is being fetched. */
    val fraction: Float? get() = when {
        total <= 0 || current <= 0 -> null
        stage == InstallStage.DOWNLOAD -> (current - 1 + (if (downloadBytes > 0) receivedBytes.toFloat() / downloadBytes else 0f).coerceIn(0f, 1f)) / total
        stage == InstallStage.CHECK_TERRAIN || stage == InstallStage.REUSE_TERRAIN -> current.toFloat() / total
        else -> null
    }?.coerceIn(0f, 1f)
}
