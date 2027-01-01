package com.bitwarden.network.service

import com.bitwarden.core.data.util.asFailure
import com.bitwarden.network.api.DigitalAssetLinkApi
import com.bitwarden.network.api.DigitalAssetLinkStatementsApi
import com.bitwarden.network.model.DigitalAssetLinkCheckResponseJson
import com.bitwarden.network.model.DigitalAssetLinkStatementJson
import com.bitwarden.network.util.isTimeoutError
import com.bitwarden.network.util.toResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ASSET_LINK_STATEMENTS_PATH = "/.well-known/assetlinks.json"
private const val ANDROID_APP_NAMESPACE = "android_app"
// The Digital Asset Links specification allows at most 10 included statement lists
// in a complete statement-list tree.
private const val MAX_INCLUDED_STATEMENT_LISTS = 10

/**
 * Primary implementation of [DigitalAssetLinkService].
 */
internal class DigitalAssetLinkServiceImpl(
    private val digitalAssetLinkApi: DigitalAssetLinkApi,
    private val digitalAssetLinkStatementsApi: DigitalAssetLinkStatementsApi,
) : DigitalAssetLinkService {

    override suspend fun checkDigitalAssetLinksRelations(
        sourceWebSite: String,
        targetPackageName: String,
        targetCertificateFingerprint: String,
        relations: List<String>,
    ): Result<DigitalAssetLinkCheckResponseJson> {
        val result = digitalAssetLinkApi
            .checkDigitalAssetLinksRelations(
                sourceWebSite = sourceWebSite,
                targetPackageName = targetPackageName,
                targetCertificateFingerprint = targetCertificateFingerprint,
                relations = relations,
            )
            .toResult()
        if (!result.exceptionOrNull().isTimeoutError()) return result

        return checkWebsiteStatements(
            sourceWebSite = sourceWebSite,
            targetPackageName = targetPackageName,
            targetCertificateFingerprint = targetCertificateFingerprint,
            relations = relations,
        )
    }

    private suspend fun checkWebsiteStatements(
        sourceWebSite: String,
        targetPackageName: String,
        targetCertificateFingerprint: String,
        relations: List<String>,
    ): Result<DigitalAssetLinkCheckResponseJson> {
        val sourceUrl = sourceWebSite
            .toHttpUrlOrNull()
            ?.takeIf { url ->
                val isRootUrl = url.encodedPath == "/" && url.query == null && url.fragment == null
                val hasCredentials = url.username.isNotEmpty() || url.password.isNotEmpty()
                url.isHttps && isRootUrl && !hasCredentials
            }
            ?: return IllegalArgumentException("Expected an HTTPS Digital Asset Links origin")
                .asFailure()
        val statementsUrl = sourceUrl.newBuilder().encodedPath(ASSET_LINK_STATEMENTS_PATH).build()
        return fetchStatements(url = statementsUrl)
            .map { statements ->
                val grantedRelations = statements
                    .asSequence()
                    .filter { statement ->
                        val target = statement.target
                        target?.namespace == ANDROID_APP_NAMESPACE &&
                            target.packageName == targetPackageName &&
                            target.certificateFingerprints.any {
                                it.equals(targetCertificateFingerprint, ignoreCase = true)
                            }
                    }
                    .flatMap { it.relations }
                    .toSet()
                DigitalAssetLinkCheckResponseJson(
                    linked = targetCertificateFingerprint.isNotBlank() &&
                        relations.isNotEmpty() &&
                        grantedRelations.containsAll(relations),
                    maxAge = null,
                    debugString = null,
                )
            }
    }

    /**
     * Fetches a statement list and follows `include` entries, which delegate to another
     * statement list (possibly on a different HTTPS origin). The specification's budget of
     * [MAX_INCLUDED_STATEMENT_LISTS] includes applies across the complete tree, whether the
     * includes form a chain or branch from one list. Fetches are de-duplicated by URL so a
     * cyclic or self-including list cannot loop forever. Any fetch or validation failure
     * fails the whole check rather than silently ignoring statements that might grant (or
     * withhold) the relations.
     */
    private suspend fun fetchStatements(
        url: HttpUrl,
    ): Result<List<DigitalAssetLinkStatementJson>> {
        val visited = mutableSetOf<String>()
        val pending = ArrayDeque<HttpUrl>().apply { addLast(url) }
        val all = mutableListOf<DigitalAssetLinkStatementJson>()
        var includeCount = 0

        while (pending.isNotEmpty()) {
            val currentUrl = pending.removeLast()
            if (!visited.add(currentUrl.toString())) continue

            val statements = digitalAssetLinkStatementsApi.getStatements(url = currentUrl)
                .toResult()
                .getOrElse { return Result.failure(it) }
            all += statements

            for (include in statements.mapNotNull { it.include }) {
                includeCount++
                if (includeCount > MAX_INCLUDED_STATEMENT_LISTS) {
                    return IllegalArgumentException(
                        "Digital Asset Links include limit exceeded",
                    ).asFailure()
                }
                val includeUrl = include.toHttpUrlOrNull()?.takeIf { candidate ->
                    candidate.isHttps &&
                        candidate.username.isEmpty() &&
                        candidate.password.isEmpty()
                } ?: return IllegalArgumentException(
                    "Expected an HTTPS Digital Asset Links include URL",
                ).asFailure()
                pending.addLast(includeUrl)
            }
        }

        return Result.success(all)
    }
}
