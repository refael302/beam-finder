package io.github.refael302.beamfinder.ui.about

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.refael302.beamfinder.BuildConfig
import io.github.refael302.beamfinder.R
import io.github.refael302.beamfinder.ui.AppViewModelProvider
import io.github.refael302.beamfinder.ui.components.BeamTopBar
import io.github.refael302.beamfinder.update.InstallErrorCodes
import io.github.refael302.beamfinder.update.ReleaseEntry
import io.github.refael302.beamfinder.update.UpdateInfo
import io.github.refael302.beamfinder.update.VersionRelation

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onHelp: () -> Unit,
    viewModel: AboutViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val email = stringResource(R.string.about_developer_email)

    Scaffold(topBar = { BeamTopBar(stringResource(R.string.about_title), onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodyMedium)

            HorizontalDivider()

            Text(stringResource(R.string.about_developer_section), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.about_developer_name), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = email,
                style = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
                modifier = Modifier.clickable {
                    context.startActivity(
                        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )

            HorizontalDivider()

            Text(stringResource(R.string.about_disclaimer_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.about_disclaimer_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedButton(onClick = onHelp, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_help))
            }

            val busy = state is UpdateUiState.Downloading ||
                state is UpdateUiState.Preparing ||
                state is UpdateUiState.AwaitingConfirmation
            val listing = state is UpdateUiState.Checking || state is UpdateUiState.LoadingReleases

            OutlinedButton(
                onClick = viewModel::checkForUpdate,
                enabled = !listing && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.about_check_update))
            }

            OutlinedButton(
                onClick = viewModel::listPreviousVersions,
                enabled = !listing && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.about_previous_versions))
            }

            UpdateStatusSection(
                state = state,
                currentVersion = viewModel.currentVersion,
                onInstall = viewModel::install,
                onCancel = viewModel::cancelInstall,
                onSelectRelease = viewModel::requestInstall,
                onConfirmDowngrade = viewModel::confirmDowngrade,
                onDismissDowngrade = viewModel::dismissDowngrade,
                onOpenUnknownSources = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                onOpenReleasePage = { info ->
                    val url = info.pageUrl ?: return@UpdateStatusSection
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
            )
        }
    }
}

@Composable
private fun UpdateStatusSection(
    state: UpdateUiState,
    currentVersion: String,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onSelectRelease: (ReleaseEntry) -> Unit,
    onConfirmDowngrade: () -> Unit,
    onDismissDowngrade: () -> Unit,
    onOpenUnknownSources: () -> Unit,
    onOpenReleasePage: (UpdateInfo) -> Unit,
) {
    val statusText = when (val st = state) {
        UpdateUiState.Idle -> null
        UpdateUiState.Checking -> stringResource(R.string.about_checking)
        UpdateUiState.LoadingReleases -> stringResource(R.string.about_loading_releases)
        UpdateUiState.UpToDate -> stringResource(R.string.about_up_to_date)
        UpdateUiState.NotSupported -> stringResource(R.string.about_update_not_supported)
        is UpdateUiState.Available ->
            stringResource(R.string.about_update_available, st.info.versionName)
        is UpdateUiState.ReleaseList -> stringResource(R.string.about_releases_heading)
        is UpdateUiState.Downloading -> downloadLabel(st.bytesRead, st.totalBytes)
        is UpdateUiState.Preparing -> stringResource(R.string.about_update_preparing)
        is UpdateUiState.AwaitingConfirmation -> stringResource(R.string.about_update_confirm)
        is UpdateUiState.NeedsPermission -> stringResource(R.string.about_update_needs_permission)
        is UpdateUiState.Error -> when (st.message) {
            "no releases yet" -> stringResource(R.string.about_no_releases)
            InstallErrorCodes.CANCELLED -> stringResource(R.string.about_update_cancelled)
            InstallErrorCodes.SIGNATURE -> stringResource(R.string.about_update_signature_mismatch)
            InstallErrorCodes.DOWNGRADE_UNSUPPORTED ->
                stringResource(R.string.about_downgrade_unsupported)
            else -> stringResource(R.string.about_update_error, st.message)
        }
    }
    if (statusText != null) {
        Text(statusText, style = MaterialTheme.typography.bodyMedium)
    }

    val notesInfo = when (val st = state) {
        is UpdateUiState.Available -> st.info
        is UpdateUiState.Downloading -> st.info
        is UpdateUiState.Preparing -> st.info
        is UpdateUiState.AwaitingConfirmation -> st.info
        is UpdateUiState.NeedsPermission -> st.info
        is UpdateUiState.Error -> st.info
        is UpdateUiState.ReleaseList -> st.pendingDowngrade
        else -> null
    }
    ReleaseNotesBlock(notesInfo?.releaseNotes)

    when (val st = state) {
        is UpdateUiState.ReleaseList -> {
            ReleaseListBlock(
                releases = st.releases,
                onSelect = onSelectRelease,
            )
            val pending = st.pendingDowngrade
            if (pending != null) {
                AlertDialog(
                    onDismissRequest = onDismissDowngrade,
                    title = { Text(stringResource(R.string.about_downgrade_title)) },
                    text = {
                        Text(
                            stringResource(
                                R.string.about_downgrade_body,
                                pending.versionName,
                                currentVersion,
                            ),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = onConfirmDowngrade) {
                            Text(stringResource(R.string.about_downgrade_confirm))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismissDowngrade) {
                            Text(stringResource(R.string.about_update_cancel))
                        }
                    },
                )
            }
        }
        is UpdateUiState.Downloading -> {
            val total = st.totalBytes
            if (total != null && total > 0L) {
                LinearProgressIndicator(
                    progress = { (st.bytesRead.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_cancel))
            }
        }
        is UpdateUiState.Preparing -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_cancel))
            }
        }
        is UpdateUiState.AwaitingConfirmation -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_cancel))
            }
            if (st.info.pageUrl != null) {
                OutlinedButton(
                    onClick = { onOpenReleasePage(st.info) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.about_update_open_release))
                }
            }
        }
        is UpdateUiState.Available -> {
            Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_button))
            }
        }
        is UpdateUiState.NeedsPermission -> {
            Button(onClick = onOpenUnknownSources, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_open_settings))
            }
            OutlinedButton(onClick = onInstall, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.about_update_button))
            }
        }
        is UpdateUiState.Error -> {
            if (st.info != null) {
                val isDowngradeBlock = st.message == InstallErrorCodes.DOWNGRADE_UNSUPPORTED
                if (!isDowngradeBlock) {
                    Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.about_update_button))
                    }
                }
                if (st.info.pageUrl != null) {
                    OutlinedButton(
                        onClick = { onOpenReleasePage(st.info) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.about_update_open_release))
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun ReleaseListBlock(
    releases: List<ReleaseEntry>,
    onSelect: (ReleaseEntry) -> Unit,
) {
    if (releases.isEmpty()) {
        Text(
            stringResource(R.string.about_no_other_releases),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        releases.forEach { entry ->
            ReleaseRow(entry = entry, onSelect = onSelect)
        }
    }
}

@Composable
private fun ReleaseRow(
    entry: ReleaseEntry,
    onSelect: (ReleaseEntry) -> Unit,
) {
    val actionLabel = when (entry.relation) {
        VersionRelation.Current -> stringResource(R.string.about_release_current)
        VersionRelation.Newer -> stringResource(R.string.about_release_update)
        VersionRelation.Older -> stringResource(R.string.about_release_install)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                stringResource(R.string.about_version, entry.info.versionName),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        if (entry.relation == VersionRelation.Current) {
            Text(
                actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            OutlinedButton(onClick = { onSelect(entry) }) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun downloadLabel(bytesRead: Long, totalBytes: Long?): String {
    val readMb = bytesRead / (1024f * 1024f)
    return if (totalBytes != null && totalBytes > 0L) {
        val totalMb = totalBytes / (1024f * 1024f)
        val percent = ((100L * bytesRead) / totalBytes).toInt().coerceIn(0, 100)
        stringResource(R.string.about_update_downloading_progress, percent, readMb, totalMb)
    } else {
        stringResource(R.string.about_update_downloading_bytes, readMb)
    }
}

/** Shows GitHub release body under the update status when notes are present. */
@Composable
private fun ReleaseNotesBlock(notes: String?) {
    val trimmed = notes?.trim().orEmpty()
    if (trimmed.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.about_update_whats_new),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            trimmed,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
