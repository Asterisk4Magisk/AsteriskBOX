// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription.usecase

import app.AppState
import app.OutboundGroupState
import app.OutboundGroupUpdateStatus
import app.SubscriptionInfo
import features.importing.ImportOutcome
import features.importing.ImportStage
import utils.resolveSubscriptionName
import features.importing.sanitizePersistedImportSummary
import features.outbound.ImportedSingBoxOutbound
import features.outbound.planOutboundImport
import features.outbound.parseFullRoutingImport
import features.outbound.detectFullRoutingContent
import features.subscription.compileSubscriptionAliasFilter
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal enum class SubscriptionUpdateTrigger {
    MANUAL,
    BATCH,
    BACKGROUND,
}

internal sealed interface OutboundSubscriptionUpdateResult {
    val isSuccessfulCheck: Boolean

    data class Success(
        val outcome: ImportOutcome<ImportedSingBoxOutbound>,
    ) : OutboundSubscriptionUpdateResult {
        override val isSuccessfulCheck: Boolean = true
    }

    data class Partial(
        val outcome: ImportOutcome<ImportedSingBoxOutbound>,
    ) : OutboundSubscriptionUpdateResult {
        override val isSuccessfulCheck: Boolean = true
    }

    data object NotModified : OutboundSubscriptionUpdateResult {
        override val isSuccessfulCheck: Boolean = true
    }

    data class Failed(
        val stage: ImportStage,
        val error: Throwable,
        val outcome: ImportOutcome<ImportedSingBoxOutbound>? = null,
    ) : OutboundSubscriptionUpdateResult {
        override val isSuccessfulCheck: Boolean = false
    }

    data class Cancelled(
        val reason: String,
    ) : OutboundSubscriptionUpdateResult {
        override val isSuccessfulCheck: Boolean = false
    }
}

internal interface SubscriptionStateGateway {
    fun snapshot(): AppState

    suspend fun compareAndSet(expected: AppState, updated: AppState): Result<Boolean>
}

internal class OutboundSubscriptionUpdater(
    private val stateGateway: SubscriptionStateGateway,
    private val prepare: suspend (
        group: OutboundGroupState,
        state: AppState,
    ) -> SubscriptionPreparation,
    private val parse: suspend (String, OutboundGroupState, AppState) -> ImportOutcome<ImportedSingBoxOutbound>,
    private val validate: suspend (AppState) -> Unit,
    private val formatDuplicateName: (name: String, ordinal: Int) -> String,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val preparePermits: Semaphore = Semaphore(2),
    private val validationCommitMutex: Mutex = Mutex(),
) {
    private val groupMutexes = ConcurrentHashMap<Int, Mutex>()

    suspend fun update(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
        onStage: (ImportStage) -> Unit = {},
    ): OutboundSubscriptionUpdateResult {
        val mutex = groupMutexes.computeIfAbsent(groupId) { Mutex() }
        return mutex.withLock {
            updateSingleFlight(groupId, trigger, onStage)
        }
    }

    private suspend fun updateSingleFlight(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
        onStage: (ImportStage) -> Unit,
    ): OutboundSubscriptionUpdateResult {
        repeat(MaxFetchAttempts) { fetchAttempt ->
            val initialState = stateGateway.snapshot()
            val group = initialState.outboundGroups.firstOrNull { it.id == groupId }
                ?: return OutboundSubscriptionUpdateResult.Cancelled("Subscription group was deleted")
            if (trigger == SubscriptionUpdateTrigger.BACKGROUND && !group.enabled) {
                return OutboundSubscriptionUpdateResult.Cancelled(
                    "Disabled subscription group was not updated",
                )
            }
            val aliasFilter = try {
                group.aliasFilter.compileSubscriptionAliasFilter()
            } catch (error: IllegalArgumentException) {
                return recordFailure(groupId, trigger, ImportStage.PARSE, error)
            }
            val prepared = try {
                onStage(ImportStage.DOWNLOAD)
                preparePermits.withPermit {
                    prepare(group, initialState)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                return recordFailure(
                    groupId = groupId,
                    trigger = trigger,
                    stage = ImportStage.DOWNLOAD,
                    error = error,
                )
            }

            when (prepared) {
                is SubscriptionPreparation.Failure -> {
                    return recordFailure(
                        groupId = groupId,
                        trigger = trigger,
                        stage = prepared.stage.toImportStage(),
                        error = prepared.error,
                    )
                }

                is SubscriptionPreparation.NotModified -> {
                    val commit = validationCommitMutex.withLock {
                        commitNotModified(
                            groupId = groupId,
                            trigger = trigger,
                            fetchedGroup = group,
                            remoteName = prepared.remoteName,
                            subscriptionInfo = prepared.subscriptionInfo,
                        )
                    }
                    if (commit === CommitResult.Refetch && fetchAttempt + 1 < MaxFetchAttempts) {
                        return@repeat
                    }
                    return commit.toPublicResult()
                }

                is SubscriptionPreparation.Success -> {
                    val (outcome, fullConfig) = try {
                        onStage(ImportStage.PARSE)
                        preparePermits.withPermit {
                            val native = withContext(Dispatchers.Default) {
                                val content = detectFullRoutingContent(prepared.content)
                                if (content != null) {
                                    parseFullRoutingImport(content)
                                } else {
                                    require(group.fullRoutingConfig.isBlank()) {
                                        "Subscription no longer contains a complete routing profile"
                                    }
                                    null
                                }
                            }
                            if (native != null) native.outcome to native.config
                            else parse(prepared.content, group, initialState) to null
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        return recordFailure(
                            groupId = groupId,
                            trigger = trigger,
                            stage = ImportStage.PARSE,
                            error = error,
                        )
                    }
                    val filteredOutcome = if (aliasFilter == null || fullConfig != null) outcome else withContext(Dispatchers.Default) {
                        outcome.withoutAliasMatches(aliasFilter)
                    }
                    val allowEmpty = fullConfig != null || (filteredOutcome.accepted.size < outcome.accepted.size && outcome.skippedCount == 0)
                    val commit = validationCommitMutex.withLock {
                        commitParsed(
                            groupId = groupId,
                            trigger = trigger,
                            fetchedGroup = group,
                            prepared = prepared,
                            outcome = filteredOutcome,
                            allowEmpty = allowEmpty,
                            fullConfig = fullConfig,
                            onStage = onStage,
                        )
                    }
                    if (commit === CommitResult.Refetch && fetchAttempt + 1 < MaxFetchAttempts) {
                        return@repeat
                    }
                    return commit.toPublicResult()
                }
            }
        }
        return OutboundSubscriptionUpdateResult.Cancelled(
            "Subscription settings changed during update",
        )
    }

    private suspend fun commitNotModified(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
        fetchedGroup: OutboundGroupState,
        remoteName: String? = null,
        subscriptionInfo: SubscriptionInfo? = null,
    ): CommitResult {
        repeat(MaxCommitAttempts) {
            val snapshot = stateGateway.snapshot()
            val currentGroup = snapshot.currentGroupOrCancelled(groupId, trigger)
                ?: return CommitResult.Cancelled
            if (currentGroup.fetchIdentity() != fetchedGroup.fetchIdentity()) {
                return CommitResult.Refetch
            }
            val now = nowMillis()
            val resolvedName = resolveAutoAssignedName(
                currentName = currentGroup.name,
                remoteName = remoteName,
                sourceUrl = currentGroup.url,
                otherGroupNames = snapshot.otherGroupNames(groupId),
            )
            val candidate = snapshot.withUpdatedGroup(groupId) { group ->
                group.copy(
                    lastUpdateAttemptAtMillis = now,
                    lastUpdatedAtMillis = now,
                    lastUpdateStatus = OutboundGroupUpdateStatus.NOT_MODIFIED,
                    lastUpdateImportedCount = 0,
                    lastUpdateSkippedCount = 0,
                    lastUpdateDuplicateCount = 0,
                    consecutiveUpdateFailures = 0,
                    lastUpdateErrorSummary = "",
                    // A 304 still carries Subscription-Userinfo, so prefer the
                    // freshly parsed value; keep the persisted one when this
                    // response reported nothing.
                    subscriptionInfo = subscriptionInfo
                        ?.takeIf { fresh -> fresh != SubscriptionInfo() }
                        ?: group.subscriptionInfo,
                    name = resolvedName ?: group.name,
                )
            }
            when (val commit = commitState(snapshot, candidate)) {
                PersistenceAttempt.Persisted -> return CommitResult.NotModified
                PersistenceAttempt.Conflict -> Unit
                is PersistenceAttempt.Failed -> {
                    return CommitResult.Failed(
                        stage = ImportStage.COMMIT,
                        error = commit.error,
                    )
                }
            }
        }
        return CommitResult.Failed(
            stage = ImportStage.COMMIT,
            error = IllegalStateException(StateChangedMessage),
        )
    }

    private suspend fun commitParsed(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
        fetchedGroup: OutboundGroupState,
        prepared: SubscriptionPreparation.Success,
        outcome: ImportOutcome<ImportedSingBoxOutbound>,
        allowEmpty: Boolean,
        fullConfig: String?,
        onStage: (ImportStage) -> Unit,
    ): CommitResult {
        repeat(MaxCommitAttempts) {
            val snapshot = stateGateway.snapshot()
            val currentGroup = snapshot.currentGroupOrCancelled(groupId, trigger)
                ?: return CommitResult.Cancelled
            if (currentGroup.fetchIdentity() != fetchedGroup.fetchIdentity()) {
                return CommitResult.Refetch
            }
            val plan = snapshot.planOutboundImport(
                groupId = groupId,
                parsed = outcome,
                replaceGroup = true,
                strict = currentGroup.strictImport,
                allowEmpty = allowEmpty,
                fullConfig = fullConfig,
            )
            if (!plan.committed) {
                val message = plan.outcome.issues.lastOrNull()?.message
                    ?: "No supported proxy outbounds were accepted"
                val failed = snapshot.failureCandidate(
                    groupId = groupId,
                    now = nowMillis(),
                    message = message,
                    skippedCount = plan.outcome.skippedCount,
                    duplicateCount = plan.outcome.duplicateCount,
                )
                when (val commit = commitState(snapshot, failed)) {
                    PersistenceAttempt.Persisted -> {
                        return CommitResult.Failed(
                            stage = ImportStage.VALIDATE,
                            error = IllegalStateException(message),
                            outcome = plan.outcome,
                        )
                    }
                    PersistenceAttempt.Conflict -> return@repeat
                    is PersistenceAttempt.Failed -> {
                        return CommitResult.Failed(
                            stage = ImportStage.COMMIT,
                            error = commit.error,
                            outcome = plan.outcome,
                        )
                    }
                }
            }

            val isPartial = plan.outcome.skippedCount > 0
            val now = nowMillis()
            val summary = if (isPartial) {
                plan.outcome.issues.firstOrNull()?.message.orEmpty()
            } else {
                ""
            }
            val resolvedName = resolveAutoAssignedName(
                currentName = currentGroup.name,
                remoteName = prepared.remoteName,
                sourceUrl = currentGroup.url,
                otherGroupNames = snapshot.otherGroupNames(groupId),
            )
            val candidate = plan.state.withUpdatedGroup(groupId) { group ->
                group.copy(
                    lastUpdateAttemptAtMillis = now,
                    lastUpdatedAtMillis = now,
                    lastUpdateStatus = if (isPartial) {
                        OutboundGroupUpdateStatus.PARTIAL
                    } else {
                        OutboundGroupUpdateStatus.SUCCESS
                    },
                    lastUpdateImportedCount = plan.outcome.accepted.size,
                    lastUpdateSkippedCount = plan.outcome.skippedCount,
                    lastUpdateDuplicateCount = plan.outcome.duplicateCount,
                    consecutiveUpdateFailures = 0,
                    lastUpdateErrorSummary = sanitizePersistedImportSummary(summary),
                    subscriptionEtag = prepared.etag,
                    subscriptionLastModified = prepared.lastModified,
                    subscriptionInfo = prepared.subscriptionInfo.takeIf { subscriptionInfo ->
                        subscriptionInfo != SubscriptionInfo()
                    } ?: group.subscriptionInfo,
                    name = resolvedName ?: group.name,
                )
            }
            try {
                onStage(ImportStage.VALIDATE)
                validate(candidate)
                if (fullConfig != null) {
                    validate(candidate.copy(activeRoutingGroupId = groupId, outboundGroups = candidate.outboundGroups.map { group ->
                        if (group.id == groupId) group.copy(enabled = true)
                        else if (group.fullConfigImport) group.copy(enabled = false) else group
                    }))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                val failed = snapshot.failureCandidate(
                    groupId = groupId,
                    now = now,
                    message = error.message ?: "Subscription validation failed",
                    skippedCount = plan.outcome.skippedCount,
                    duplicateCount = plan.outcome.duplicateCount,
                )
                when (val commit = commitState(snapshot, failed)) {
                    PersistenceAttempt.Persisted -> {
                        return CommitResult.Failed(
                            stage = ImportStage.VALIDATE,
                            error = error,
                            outcome = plan.outcome,
                        )
                    }
                    PersistenceAttempt.Conflict -> return@repeat
                    is PersistenceAttempt.Failed -> {
                        return CommitResult.Failed(
                            stage = ImportStage.COMMIT,
                            error = commit.error,
                            outcome = plan.outcome,
                        )
                    }
                }
            }
            onStage(ImportStage.COMMIT)
            when (val commit = commitState(snapshot, candidate)) {
                PersistenceAttempt.Persisted -> {
                    return if (isPartial) {
                        CommitResult.Partial(plan.outcome)
                    } else {
                        CommitResult.Success(plan.outcome)
                    }
                }
                PersistenceAttempt.Conflict -> Unit
                is PersistenceAttempt.Failed -> {
                    return CommitResult.Failed(
                        stage = ImportStage.COMMIT,
                        error = commit.error,
                        outcome = plan.outcome,
                    )
                }
            }
        }
        return CommitResult.Failed(
            stage = ImportStage.COMMIT,
            error = IllegalStateException(StateChangedMessage),
            outcome = outcome,
        )
    }

    private suspend fun recordFailure(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
        stage: ImportStage,
        error: Throwable,
        skippedCount: Int = 0,
        duplicateCount: Int = 0,
    ): OutboundSubscriptionUpdateResult = validationCommitMutex.withLock {
        val message = error.message ?: "Subscription update failed"
        repeat(MaxCommitAttempts) {
            val snapshot = stateGateway.snapshot()
            if (snapshot.currentGroupOrCancelled(groupId, trigger) == null) {
                return@withLock OutboundSubscriptionUpdateResult.Cancelled(
                    "Subscription group is no longer eligible for update",
                )
            }
            val candidate = snapshot.failureCandidate(
                groupId = groupId,
                now = nowMillis(),
                message = message,
                skippedCount = skippedCount,
                duplicateCount = duplicateCount,
            )
            when (val commit = commitState(snapshot, candidate)) {
                PersistenceAttempt.Persisted -> {
                    return@withLock OutboundSubscriptionUpdateResult.Failed(
                        stage = stage,
                        error = error,
                    )
                }
                PersistenceAttempt.Conflict -> Unit
                is PersistenceAttempt.Failed -> {
                    return@withLock OutboundSubscriptionUpdateResult.Failed(
                        stage = ImportStage.COMMIT,
                        error = commit.error,
                    )
                }
            }
        }
        OutboundSubscriptionUpdateResult.Failed(
            stage = ImportStage.COMMIT,
            error = IllegalStateException(StateChangedMessage),
        )
    }

    private fun AppState.currentGroupOrCancelled(
        groupId: Int,
        trigger: SubscriptionUpdateTrigger,
    ): OutboundGroupState? {
        val group = outboundGroups.firstOrNull { it.id == groupId } ?: return null
        if (trigger == SubscriptionUpdateTrigger.BACKGROUND && !group.enabled) return null
        return group
    }

    private suspend fun commitState(
        expected: AppState,
        candidate: AppState,
    ): PersistenceAttempt {
        val result = stateGateway.compareAndSet(expected, candidate)
        val error = result.exceptionOrNull()
        if (error != null) return PersistenceAttempt.Failed(error)
        return if (result.getOrThrow()) {
            PersistenceAttempt.Persisted
        } else {
            PersistenceAttempt.Conflict
        }
    }

    private fun AppState.withUpdatedGroup(
        groupId: Int,
        transform: (OutboundGroupState) -> OutboundGroupState,
    ): AppState = copy(
        outboundGroups = outboundGroups.map { group ->
            if (group.id == groupId) transform(group) else group
        },
    )

    /** Titles of every group but [groupId]; keeps auto-assigned names unique. */
    private fun AppState.otherGroupNames(groupId: Int): List<String> =
        outboundGroups.filter { group -> group.id != groupId }.map { group -> group.name }

    private fun AppState.failureCandidate(
        groupId: Int,
        now: Long,
        message: String,
        skippedCount: Int,
        duplicateCount: Int,
    ): AppState = withUpdatedGroup(groupId) { group ->
        group.copy(
            lastUpdateAttemptAtMillis = now,
            lastUpdateStatus = OutboundGroupUpdateStatus.FAILED,
            lastUpdateImportedCount = 0,
            lastUpdateSkippedCount = skippedCount,
            lastUpdateDuplicateCount = duplicateCount,
            consecutiveUpdateFailures = group.consecutiveUpdateFailures + 1,
            lastUpdateErrorSummary = sanitizePersistedImportSummary(message),
        )
    }

    private fun OutboundGroupState.fetchIdentity(): FetchIdentity = FetchIdentity(
        url = url,
        aliasFilter = aliasFilter,
        fullConfigImport = fullConfigImport,
        userAgent = userAgent,
        requestHeaders = requestHeaders,
        updateViaProxy = updateViaProxy,
        ageSecretKey = ageSecretKey,
        etag = subscriptionEtag,
        lastModified = subscriptionLastModified,
    )

    /**
     * Resolve a new group title when the user has not supplied one themselves.
     *
     * Returns `null` when the current name is non-blank (the user already named
     * the group, and a later sync must not silently rename it) or when neither
     * the server nor the URL yields anything usable.
     */
    private fun resolveAutoAssignedName(
        currentName: String,
        remoteName: String?,
        sourceUrl: String,
        otherGroupNames: Collection<String>,
    ): String? {
        if (currentName.isNotBlank()) return null
        // `remoteName` is the already-decoded `Content-Disposition` filename
        // when the server supplied one; see utils.SubscriptionNaming for the
        // full resolution order and the (N) disambiguation.
        return resolveSubscriptionName(
            preferredName = remoteName,
            subscriptionUrl = sourceUrl,
            takenNames = otherGroupNames,
            formatDuplicate = formatDuplicateName,
        )
    }

    private fun SubscriptionSyncStage.toImportStage(): ImportStage = when (this) {
        SubscriptionSyncStage.Downloading -> ImportStage.DOWNLOAD
        SubscriptionSyncStage.Decrypting -> ImportStage.DECRYPT
        SubscriptionSyncStage.Verifying -> ImportStage.VALIDATE
    }

    private sealed interface CommitResult {
        data class Success(
            val outcome: ImportOutcome<ImportedSingBoxOutbound>,
        ) : CommitResult

        data class Partial(
            val outcome: ImportOutcome<ImportedSingBoxOutbound>,
        ) : CommitResult

        data object NotModified : CommitResult
        data object Refetch : CommitResult
        data object Cancelled : CommitResult

        data class Failed(
            val stage: ImportStage,
            val error: Throwable,
            val outcome: ImportOutcome<ImportedSingBoxOutbound>? = null,
        ) : CommitResult
    }

    private sealed interface PersistenceAttempt {
        data object Persisted : PersistenceAttempt
        data object Conflict : PersistenceAttempt
        data class Failed(val error: Throwable) : PersistenceAttempt
    }

    private fun CommitResult.toPublicResult(): OutboundSubscriptionUpdateResult = when (this) {
        is CommitResult.Success -> OutboundSubscriptionUpdateResult.Success(outcome)
        is CommitResult.Partial -> OutboundSubscriptionUpdateResult.Partial(outcome)
        CommitResult.NotModified -> OutboundSubscriptionUpdateResult.NotModified
        CommitResult.Refetch -> OutboundSubscriptionUpdateResult.Cancelled(
            "Subscription settings changed during update",
        )
        CommitResult.Cancelled -> OutboundSubscriptionUpdateResult.Cancelled(
            "Subscription group is no longer eligible for update",
        )
        is CommitResult.Failed -> OutboundSubscriptionUpdateResult.Failed(
            stage = stage,
            error = error,
            outcome = outcome,
        )
    }

    private data class FetchIdentity(
        val url: String,
        val aliasFilter: String,
        val fullConfigImport: Boolean,
        val userAgent: String,
        val requestHeaders: Map<String, String>?,
        val updateViaProxy: Boolean,
        val ageSecretKey: String,
        val etag: String,
        val lastModified: String,
    )

    private companion object {
        const val MaxFetchAttempts = 2
        const val MaxCommitAttempts = 2
        const val StateChangedMessage = "Application state changed during subscription update"
    }
}

private fun ImportOutcome<ImportedSingBoxOutbound>.withoutAliasMatches(
    filter: Regex,
): ImportOutcome<ImportedSingBoxOutbound> {
    val retained = accepted.filterNot { outbound -> filter.containsMatchIn(outbound.remarks) }
    val ignoredCount = accepted.size - retained.size
    if (ignoredCount == 0) return this
    return ImportOutcome(
        format = format,
        detectedCount = detectedCount - ignoredCount,
        accepted = retained,
        duplicateCount = duplicateCount,
        issues = issues,
        mutations = mutations,
        priorOmittedDetailCount = omittedDetailCount,
    )
}
