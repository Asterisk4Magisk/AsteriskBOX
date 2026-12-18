// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.subscription.runtime

import engine.proxy.LocalProxyOptions
import engine.proxy.availableLocalProxy
import java.net.InetSocketAddress
import java.net.Proxy

internal data class AndroidSubscriptionFetchOptions(
    val useRunningProxy: Boolean = false,
    val fallbackProxy: LocalProxyOptions? = null,
    val requestHeaders: Map<String, String>? = null,
)

internal data class AndroidSubscriptionProxy(
    val proxy: Proxy,
    val username: String,
    val password: String,
)

internal suspend fun AndroidSubscriptionFetchOptions.toHttpProxy(): AndroidSubscriptionProxy? {
    if (!useRunningProxy) return null
    val runtimeOptions = availableLocalProxy { fallbackProxy } ?: return null
    return AndroidSubscriptionProxy(
        proxy = Proxy(
            Proxy.Type.HTTP,
            InetSocketAddress(runtimeOptions.host, runtimeOptions.port),
        ),
        username = runtimeOptions.username,
        password = runtimeOptions.password,
    )
}
