package io.github.refael302.beamfinder.update

data class UpdateInfo(
    val versionName: String,
    val releaseNotes: String? = null,
    val pageUrl: String? = null,
    val downloadUrl: String? = null,
)

/** How a catalog entry relates to the running app version. */
enum class VersionRelation {
    Current,
    Newer,
    Older,
}

data class ReleaseEntry(
    val info: UpdateInfo,
    val relation: VersionRelation,
)

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val info: UpdateInfo) : UpdateResult

    /** This distribution does not self-update (e.g. Google Play). */
    data object NotSupported : UpdateResult
    data class Error(val message: String) : UpdateResult
}

sealed interface ReleaseListResult {
    data class Ok(val releases: List<ReleaseEntry>) : ReleaseListResult

    /** This distribution does not self-update (e.g. Google Play). */
    data object NotSupported : ReleaseListResult
    data class Error(val message: String) : ReleaseListResult
}

interface UpdateChecker {
    suspend fun check(currentVersion: String): UpdateResult
    suspend fun listReleases(currentVersion: String): ReleaseListResult
}

sealed interface InstallProgress {
    /** [totalBytes] is null when the server did not send Content-Length. */
    data class Downloading(val bytesRead: Long, val totalBytes: Long?) : InstallProgress
    data object Preparing : InstallProgress
    data object AwaitingConfirmation : InstallProgress
}

sealed interface InstallResult {
    data object Success : InstallResult
    data object NotSupported : InstallResult

    /** User must allow "install unknown apps" for this app first. */
    data object NeedsPermission : InstallResult
    data class Error(val message: String) : InstallResult
}

/** Stable InstallResult.Error.message values mapped to UI strings. */
object InstallErrorCodes {
    const val CANCELLED = "install_cancelled"
    const val SIGNATURE = "signature_mismatch"
    const val DOWNGRADE_UNSUPPORTED = "downgrade_unsupported"
}

interface UpdateInstaller {
    suspend fun install(
        info: UpdateInfo,
        onProgress: (InstallProgress) -> Unit = {},
    ): InstallResult
}

/** Classifies [candidate] against the running [current] version. */
fun versionRelation(current: SemVer, candidate: SemVer): VersionRelation = when {
    candidate == current -> VersionRelation.Current
    candidate > current -> VersionRelation.Newer
    else -> VersionRelation.Older
}
