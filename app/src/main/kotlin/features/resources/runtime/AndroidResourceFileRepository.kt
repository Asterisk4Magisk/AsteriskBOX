// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.resources.runtime

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.content.Context
import android.net.Uri
import app.R
import app.AppState
import app.CustomResourceFileState
import app.ResourceFileKind
import app.ResourceFileUpdateSource
import app.ResourceFilesStatus
import app.urlFor
import app.modes.isRootRunMode
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import features.resources.ResourceFileUpdateOptions
import features.resources.isDirectCidrResource
import features.resources.requireValidCidrResource
import features.resources.ResourceTextEditorSnapshot
import features.resources.ResourceTextFileOrigin
import engine.root.publication.RootCoreRemovalCommand
import engine.singbox.config.validateSingBoxRuntimeConfiguration
import features.resources.isSingBoxJsonRuleSet
import features.resources.isEditableResource
import features.resources.isHostsResource
import features.resources.SingBoxRuleSetFileFormat
import features.resources.singBoxRuleSetFormatOrNull
import engine.singbox.readSingBoxBinaryRuleSet
import java.io.File
import features.resources.runtime.writeResourceAtomically as writeAtomically
import features.resources.requireValidHostsResource
import features.resources.InvalidSingBoxJsonRuleSetException
import features.resources.resourceTextEditorSnapshot
import features.resources.requireValidJsonRuleSetStructure
import system.AndroidRootShellGateway
import system.RootShellGateway
import system.ShellExecOptions

internal class AndroidResourceFileRepository(
    context: Context,
    private val currentAppState: () -> AppState,
    private val rootShell: RootShellGateway = AndroidRootShellGateway(),
) {
    private val appContext = context.applicationContext
    private val store = AndroidResourceFileStore(appContext)
    private val downloader = AndroidResourceFileDownloader()
    private val customResourceMutationLock = Any()

    suspend fun status(customResourceFiles: List<CustomResourceFileState> = emptyList()): ResourceFilesStatus =
        withContext(Dispatchers.IO) {
            store.status(customResourceFiles)
        }

    suspend fun hasCustomSingBoxCore(): Boolean = withContext(Dispatchers.IO) {
        store.hasCustomSingBoxCore()
    }

    suspend fun readCidrText(kind: ResourceFileKind): String = withContext(Dispatchers.IO) {
        require(kind.isDirectCidrResource())
        store.file(kind).readText()
    }

    suspend fun saveCidrText(kind: ResourceFileKind, original: String, content: String) =
        withContext(Dispatchers.IO) {
            requireValidCidrResource(kind, content)
            val target = store.file(kind)
            writeAtomically(target) { output ->
                if (!target.isFile || target.readText() != original) {
                    throw ResourceFileChangedException(target.name)
                }
                output.write(content.toByteArray())
            }
        }

    suspend fun restoreBundledDefaults(resourceFileSource: Int): ResourceFilesStatus = withContext(Dispatchers.IO) {
        store.restoreBundledDefaults(resourceFileSource)
        synchronized(customResourceMutationLock) {
            store.restoreBundledCustomRuleSets(currentAppState().customResourceFiles)
        }
        store.currentStatus(currentAppState().customResourceFiles)
    }

    suspend fun deleteCustom(
        customFile: CustomResourceFileState,
        customResourceFiles: List<CustomResourceFileState>,
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        synchronized(customResourceMutationLock) {
            store.deleteCustom(customFile)
        }
        store.currentStatus(customResourceFiles)
    }

    suspend fun renameCustom(
        previousFile: CustomResourceFileState,
        customFile: CustomResourceFileState,
        customResourceFiles: List<CustomResourceFileState>,
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        synchronized(customResourceMutationLock) {
            val source = store.file(previousFile)
            val target = store.file(customFile)
            if (source.absolutePath != target.absolutePath) {
                val candidate = store.stageCustomCandidate(customFile, source)
                publishCustomCandidate(
                    customFile = customFile,
                    candidate = candidate,
                    requireCurrentMetadata = false,
                    expectedLiveFile = previousFile,
                )
                try {
                    requireCurrentCustomFile(previousFile, currentAppState())
                    store.deleteCustom(previousFile)
                } catch (error: Throwable) {
                    val _ = runCatching { store.deleteCustom(customFile) }
                    throw error
                }
            }
        }
        store.currentStatus(customResourceFiles)
    }

    suspend fun update(
        source: ResourceFileUpdateSource,
        options: ResourceFileUpdateOptions,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        updateTargets(
            downloads = ResourceFileKind.entries.mapNotNull { kind -> kind.toDownloadTargetOrNull(source) } +
                customResourceFiles.mapNotNull { customFile -> customFile.toDownloadTargetOrNull() },
            options = options,
            customResourceFiles = customResourceFiles,
        )
    }

    suspend fun update(
        kind: ResourceFileKind,
        source: ResourceFileUpdateSource,
        options: ResourceFileUpdateOptions,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        updateTargets(
            downloads = listOfNotNull(kind.toDownloadTargetOrNull(source)),
            options = options,
            customResourceFiles = customResourceFiles,
        )
    }

    suspend fun updateCustom(
        customFile: CustomResourceFileState,
        options: ResourceFileUpdateOptions,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        updateTargets(
            downloads = listOfNotNull(customFile.toDownloadTargetOrNull()),
            options = options,
            customResourceFiles = customResourceFiles,
        )
    }

    suspend fun updateCustomBatch(
        customFiles: List<CustomResourceFileState>,
        options: ResourceFileUpdateOptions,
        allCustomResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        updateTargets(
            downloads = customFiles.mapNotNull { customFile -> customFile.toDownloadTargetOrNull() },
            options = options,
            customResourceFiles = allCustomResourceFiles,
            continueAfterFailure = true,
        )
    }

    private suspend fun updateTargets(
        downloads: List<ResourceFileDownloadTarget>,
        options: ResourceFileUpdateOptions,
        customResourceFiles: List<CustomResourceFileState>,
        continueAfterFailure: Boolean = false,
    ): ResourceFilesStatus {
        if (downloads.isEmpty()) {
            return store.currentStatus(customResourceFiles)
        }
        store.dataDir.mkdirs()
        AndroidResourceFileDownloadCancellation.begin()
        currentCoroutineContext().ensureActive()
        val notifier = AndroidResourceFileDownloadNotifier(appContext)
        val downloadProxy = options.toHttpProxy()
        if (downloadProxy != null) {
            AndroidResourceFileLogger.info(
                "Resource file update will use local proxy ${downloadProxy.host}:${downloadProxy.port}",
            )
        }
        fun downloadOnly(indexed: IndexedValue<ResourceFileDownloadTarget>) {
            val index = indexed.index
            val download = indexed.value
            val workingFile = download.candidateFactory?.invoke() ?: download.targetFile
            try {
                notifier.showProgress(download.displayName, progress = null, force = true)
                downloader.download(download.url, workingFile, downloadProxy) { downloadedBytes, totalBytes ->
                    notifier.showProgress(
                        fileName = download.displayName,
                        progress = overallProgress(
                            fileIndex = index,
                            fileCount = downloads.size,
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                        ),
                    )
                }
                download.publishCandidate?.invoke(workingFile) ?: download.applyPermissions()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (error is AndroidResourceFileDownloadCancelledException) throw error
                throw ResourceFileDownloadFailedException(download.displayName, error)
            } finally {
                if (download.candidateFactory != null) workingFile.delete()
            }
        }
        suspend fun download(indexed: IndexedValue<ResourceFileDownloadTarget>) {
            val download = indexed.value
            try {
                downloadOnly(indexed)
                if (download.coreCandidate) {
                    installOrPublishCoreCandidate {
                        store.normalizeSingBoxCoreCandidate(download.targetFile)
                    }
                }
            } finally {
                if (download.coreCandidate) download.targetFile.delete()
            }
        }
        val indexedDownloads = downloads.withIndex().toList()
        val result = runCatching {
            if (continueAfterFailure) {
                require(indexedDownloads.none { it.value.coreCandidate })
                val batchResult = runResourceFileBatch(indexedDownloads, ::downloadOnly)
                if (batchResult.failures.isNotEmpty()) {
                    throw ResourceFileBatchDownloadFailedException(
                        succeededFileNames = batchResult.succeeded.map { indexed -> indexed.value.displayName },
                        failures = batchResult.failures.map { failure ->
                            ResourceFileBatchDownloadFailure(
                                fileName = failure.target.value.displayName,
                                error = failure.error,
                            )
                        },
                    )
                }
            } else {
                indexedDownloads.forEach { indexed -> download(indexed) }
            }
            store.currentStatus(customResourceFiles)
        }
        result.onSuccess {
            val _ = runCatching { notifier.dismiss() }
        }.onFailure { error ->
            when (error) {
                is CancellationException -> {
                    throw error
                }

                is AndroidResourceFileDownloadCancelledException -> {
                    AndroidResourceFileLogger.info("Resource file update cancelled")
                    val _ = runCatching { notifier.dismiss() }
                }

                else -> {
                    AndroidResourceFileLogger.error("Failed to update resource files", error)
                    val _ = runCatching { notifier.showFailed(error.message ?: error::class.simpleName.orEmpty()) }
                }
            }
        }
        return result.getOrElse { error ->
            if (error is CancellationException) {
                throw error
            }
            if (error is AndroidResourceFileDownloadCancelledException) {
                throw AndroidResourceFileDownloadCancelledException(
                    appContext.getString(R.string.resource_file_download_notification_cancelled),
                )
            }
            throw error
        }
    }

    private fun CustomResourceFileState.toDownloadTargetOrNull(): ResourceFileDownloadTarget? {
        val target = store.file(this)
        if (ResourceFileKind.entries.any { kind -> kind.fileName == target.name }) return null
        val updateUrl = url.trim()
        if (updateUrl.isBlank()) return null
        if (!name.isEditableResource()) {
            return ResourceFileDownloadTarget(
                displayName = name,
                url = updateUrl,
                targetFile = target,
            )
        }
        val expectedTargetRevision = target.resourceFileRevision()
        return ResourceFileDownloadTarget(
            displayName = name,
            url = updateUrl,
            targetFile = target,
            candidateFactory = { store.createCustomDownloadCandidate(this) },
            publishCandidate = { candidate ->
                publishCustomCandidate(
                    customFile = this,
                    candidate = candidate,
                    expectedTargetRevision = expectedTargetRevision,
                )
            },
        )
    }

    private fun ResourceFileKind.toDownloadTargetOrNull(source: ResourceFileUpdateSource): ResourceFileDownloadTarget? {
        val updateUrl = source.urlFor(this)?.trim().orEmpty()
        if (updateUrl.isBlank()) return null
        val coreCandidate = this == ResourceFileKind.SingBoxCore
        return ResourceFileDownloadTarget(
            displayName = displayName,
            url = updateUrl,
            targetFile = if (coreCandidate) store.createSingBoxCoreDownloadCandidate() else store.file(this),
            applyPermissions = { if (!coreCandidate) store.applyPermissions(this) },
            coreCandidate = coreCandidate,
        )
    }

    suspend fun replaceCustom(
        customFile: CustomResourceFileState,
        uri: Uri,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        if (customFile.name.isEditableResource()) {
            val expectedTargetRevision = store.file(customFile).resourceFileRevision()
            publishCustomCandidate(
                customFile = customFile,
                candidate = store.stageCustomCandidate(customFile, uri),
                expectedTargetRevision = expectedTargetRevision,
            )
        } else {
            store.replaceCustom(customFile, uri)
        }
        store.currentStatus(customResourceFiles)
    }

    suspend fun readCustomText(
        customFile: CustomResourceFileState,
    ): ResourceTextEditorSnapshot = withContext(Dispatchers.IO) {
        require(customFile.name.isEditableResource()) { "${customFile.name} is not an editable resource" }
        resourceTextEditorSnapshot(store.readCustomTextOrNull(customFile), customFile.name)
    }

    suspend fun readCustomRuleSetPreview(customFile: CustomResourceFileState): String = withContext(Dispatchers.IO) {
        require(customFile.name.singBoxRuleSetFormatOrNull() == SingBoxRuleSetFileFormat.Binary)
        // Preview always uses the bundled core, never a custom ROOT executable.
        readSingBoxBinaryRuleSet(
            coreFile = File(appContext.applicationInfo.nativeLibraryDir, "libsing-box.so"),
            sourceFile = store.file(customFile),
            cacheDirectory = appContext.cacheDir,
        )
    }

    suspend fun saveCustomText(
        customFile: CustomResourceFileState,
        content: String,
        expectedOrigin: ResourceTextFileOrigin,
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        require(customFile.name.isEditableResource()) { "${customFile.name} is not an editable resource" }
        val liveFiles = currentAppState().customResourceFiles
        publishCustomCandidate(
            customFile = customFile,
            candidate = store.stageCustomCandidate(customFile, content),
            expectedTargetRevision = expectedOrigin.expectedResourceFileRevision(),
        )
        store.currentStatus(liveFiles)
    }

    suspend fun replace(
        kind: ResourceFileKind,
        uri: Uri,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        if (kind == ResourceFileKind.SingBoxCore) {
            installOrPublishCoreCandidate { store.stageSingBoxCoreCandidate(uri) }
        } else {
            store.replace(kind, uri)
        }
        store.currentStatus(customResourceFiles)
    }

    suspend fun restoreBundled(
        kind: ResourceFileKind,
        customResourceFiles: List<CustomResourceFileState> = emptyList(),
    ): ResourceFilesStatus = withContext(Dispatchers.IO) {
        if (kind == ResourceFileKind.SingBoxCore) {
            removeCustomSingBoxCore()
        } else {
            store.restoreBundled(kind)
        }
        store.currentStatus(customResourceFiles)
    }

    private suspend fun removeCustomSingBoxCore() {
        val target = store.file(ResourceFileKind.SingBoxCore)
        sharedCoreReplacementCoordinator.execute(
            targetOwnerUid = target::coreBinaryOwnerUidOrNull,
            rootModeActive = { currentAppState().runMode.isRootRunMode() },
            candidateFactory = { },
            installInitial = {},
            replaceAppOwned = { check(target.delete()) { "Failed to remove the custom sing-box core" } },
            replaceWithRoot = {
                val result = rootShell.exec(
                    RootCoreRemovalCommand.build(target.absolutePath),
                    ShellExecOptions(logFailure = false),
                )
                check(result.errno == 0) { result.stderr.ifBlank { "Failed to remove the custom sing-box core" } }
            },
            deferRootOwned = { error(appContext.getString(R.string.settings_root_required)) },
        )
    }

    private suspend fun installOrPublishCoreCandidate(
        candidateFactory: () -> File,
    ) {
        executeCoreCandidateInstall(candidateFactory) {
            error(appContext.getString(R.string.settings_root_required))
        }
    }

    private suspend fun executeCoreCandidateInstall(
        candidateFactory: () -> File,
        deferRootOwned: suspend () -> Unit,
    ) {
        val target = store.file(ResourceFileKind.SingBoxCore)
        sharedCoreReplacementCoordinator.execute(
            targetOwnerUid = target::coreBinaryOwnerUidOrNull,
            rootModeActive = { currentAppState().runMode.isRootRunMode() },
            candidateFactory = candidateFactory,
            installInitial = { candidate -> installInitialCoreCandidate(candidate) },
            replaceAppOwned = { candidate -> replaceAppOwnedCoreCandidate(candidate) },
            replaceWithRoot = { candidate -> replaceCoreCandidateWithRoot(candidate) },
            deferRootOwned = deferRootOwned,
        )
    }

    private fun installInitialCoreCandidate(candidate: File) {
        try {
            val installed = store.installInitialSingBoxCoreCandidate(candidate)
            require(installed || store.file(ResourceFileKind.SingBoxCore).isFile) {
                "Failed to install the initial sing-box core"
            }
        } finally {
            candidate.delete()
        }
    }

    private fun replaceAppOwnedCoreCandidate(candidate: File) {
        try {
            store.replaceSingBoxCoreCandidate(candidate)
        } finally {
            candidate.delete()
        }
    }

    private suspend fun replaceCoreCandidateWithRoot(candidate: File) {
        try {
            val target = store.file(ResourceFileKind.SingBoxCore)
            val removal = rootShell.exec(
                RootCoreRemovalCommand.build(target.absolutePath),
                ShellExecOptions(logFailure = false),
            )
            if (removal.errno != 0) {
                error(removal.stderr.ifBlank { "Failed to remove the existing sing-box core" })
            }
            store.replaceSingBoxCoreCandidate(candidate)
        } finally {
            candidate.delete()
        }
    }

    private fun publishCustomCandidate(
        customFile: CustomResourceFileState,
        candidate: File,
        requireCurrentMetadata: Boolean = true,
        expectedTargetRevision: ResourceFileRevision? = null,
        expectedLiveFile: CustomResourceFileState? = if (requireCurrentMetadata) customFile else null,
    ) {
        synchronized(customResourceMutationLock) {
            val target = store.file(customFile)
            publishValidatedResourceCandidate(
                candidate = candidate,
                target = target,
                mode = expectedTargetRevision.publicationMode(),
                allowEmpty = customFile.name.isHostsResource(),
            ) { stagedFile ->
                expectedLiveFile?.let { expected ->
                    requireCurrentCustomFile(expected, currentAppState())
                }
                val validationState = if (requireCurrentMetadata) {
                    currentAppState()
                } else {
                    val expected = checkNotNull(expectedLiveFile)
                    val liveState = currentAppState()
                    requireCurrentCustomFile(expected, liveState)
                    liveState.copy(
                        customResourceFiles = liveState.customResourceFiles.map { liveFile ->
                            if (liveFile.id == expected.id) customFile else liveFile
                        },
                    )
                }
                expectedTargetRevision?.let { expected ->
                    requireResourceFileRevisionUnchanged(target, expected)
                }
                if (customFile.name.isSingBoxJsonRuleSet()) {
                    requireValidJsonRuleSetStructure(stagedFile.readText())
                }
                if (customFile.name.isHostsResource()) {
                    requireValidHostsResource(stagedFile.readText())
                }
                try {
                    validateSingBoxRuntimeConfiguration(
                        context = appContext,
                        state = validationState,
                        customResourceFileOverrides = mapOf(customFile.id to stagedFile),
                    )
                } catch (error: Throwable) {
                    if (!customFile.name.isSingBoxJsonRuleSet()) throw error
                    throw InvalidSingBoxJsonRuleSetException(error)
                }
                expectedLiveFile?.let { expected ->
                    requireCurrentCustomFile(expected, currentAppState())
                }
            }
        }
    }

    private fun requireCurrentCustomFile(
        customFile: CustomResourceFileState,
        state: AppState,
    ) {
        check(state.customResourceFiles.any { liveFile -> liveFile == customFile }) {
            "${customFile.name} is no longer the current resource file"
        }
    }
}

private fun ResourceFileRevision?.publicationMode(): ResourceFilePublicationMode {
    return if (this?.exists == false) {
        ResourceFilePublicationMode.CreateNew
    } else {
        ResourceFilePublicationMode.Replace
    }
}

private data class ResourceFileDownloadTarget(
    val displayName: String,
    val url: String,
    val targetFile: File,
    val applyPermissions: () -> Unit = {},
    val coreCandidate: Boolean = false,
    val candidateFactory: (() -> File)? = null,
    val publishCandidate: ((File) -> Unit)? = null,
)

private class ResourceFileDownloadFailedException(
    fileName: String,
    cause: Throwable,
) : RuntimeException("$fileName: ${cause.message ?: cause::class.simpleName.orEmpty()}", cause)
