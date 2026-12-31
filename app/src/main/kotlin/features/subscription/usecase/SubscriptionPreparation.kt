// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription.usecase

import app.AppState
import app.OutboundGroupState
import app.SubscriptionInfo
import engine.proxy.toLocalProxyOptions
import features.importing.ImportStage
import features.subscription.runtime.AndroidSubscriptionFetchOptions

internal sealed interface SubscriptionPreparation {
    data class Success(
        val content: String,
        val subscriptionInfo: SubscriptionInfo,
        val etag: String,
        val lastModified: String,
        val remoteName: String?,
    ) : SubscriptionPreparation

    data class NotModified(
        val subscriptionInfo: SubscriptionInfo,
        val remoteName: String?,
    ) : SubscriptionPreparation

    data class Failure(
        val stage: ImportStage,
        val error: Throwable,
    ) : SubscriptionPreparation
}

internal fun AppState.toSubscriptionFetchOptions(group: OutboundGroupState): AndroidSubscriptionFetchOptions {
    return AndroidSubscriptionFetchOptions(
        useRunningProxy = group.updateViaProxy,
        fallbackProxy = toLocalProxyOptions(),
        requestHeaders = group.requestHeaders,
    )
}
