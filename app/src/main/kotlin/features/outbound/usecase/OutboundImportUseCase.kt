// Copyright 2026, AsteriskBOX contributors
// SPDX-License-Identifier: GPL-3.0

package features.outbound.usecase

import features.importing.ImportOutcome
import features.outbound.model.ImportedSingBoxOutbound
import features.outbound.usecase.importer.MihomoProviderFetcher
import features.outbound.usecase.importer.MihomoProviderImportContext
import features.outbound.usecase.importer.MihomoProviderRequest
import features.outbound.usecase.importer.OutboundImportPipeline
import features.outbound.usecase.importer.SingBoxOutboundConfigFormatter
import features.subscription.runtime.fetchMihomoProvider

// A named object instead of a SAM lambda: a suspend fun-interface lambda in a default
// argument crashes the Kotlin JVM backend (AddContinuationLowering assertion).
private object DefaultMihomoProviderFetcher : MihomoProviderFetcher {
    override suspend fun fetch(request: MihomoProviderRequest): String = fetchMihomoProvider(request)
}

internal suspend fun parseOutboundImportContent(
    content: String,
    jsonFormatter: SingBoxOutboundConfigFormatter,
    providerFetcher: MihomoProviderFetcher = DefaultMihomoProviderFetcher,
    sourceUrl: String? = null,
): ImportOutcome<ImportedSingBoxOutbound> {
    return OutboundImportPipeline.parseOutcome(
        content = content,
        jsonFormatter = jsonFormatter,
        providerContext = MihomoProviderImportContext(
            fetcher = providerFetcher,
            urls = setOfNotNull(sourceUrl),
        ),
    )
}
