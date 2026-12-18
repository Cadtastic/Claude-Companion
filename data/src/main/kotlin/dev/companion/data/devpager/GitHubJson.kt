package dev.companion.data.devpager

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The few fields of GitHub REST responses the dev pager reads (API version
 * 2026-03-10). Everything else is ignored, so new fields never break parsing.
 */

internal val gitHubJson: Json =
    Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

@Serializable
internal data class GhPull(
    val number: Int,
    val title: String = "",
    val draft: Boolean = false,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("updated_at") val updatedAt: String = "",
    val user: GhUser? = null,
    val head: GhHead,
)

@Serializable
internal data class GhUser(val login: String = "")

@Serializable
internal data class GhHead(val ref: String = "", val sha: String)

@Serializable
internal data class GhCheckRuns(@SerialName("check_runs") val checkRuns: List<GhCheckRun> = emptyList())

@Serializable
internal data class GhCheckRun(
    val id: Long,
    val name: String = "",
    val status: String = "",
    val conclusion: String? = null,
    val app: GhApp? = null,
    val output: GhOutput? = null,
)

@Serializable
internal data class GhApp(val slug: String? = null)

@Serializable
internal data class GhOutput(val title: String? = null, val summary: String? = null)

@Serializable
internal data class GhCombinedStatus(val statuses: List<GhStatus> = emptyList())

@Serializable
internal data class GhStatus(
    val id: Long,
    val context: String = "",
    val state: String = "",
    val description: String? = null,
)

@Serializable
internal data class GhAnnotation(
    val path: String = "",
    @SerialName("start_line") val startLine: Int? = null,
    @SerialName("annotation_level") val level: String? = null,
    val title: String? = null,
    val message: String = "",
)
