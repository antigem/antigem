package ai.antigem.data.gitlab

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * What AntiGem reads from GitLab's REST API v4, and how it reads it. GitLab.com only for now; the JSON stays in this
 * file so it can be tested without Android (the app makes the requests itself, see [GitLabManager]).
 */
object GitLabApi {
    const val HOST = "gitlab.com"
    const val BASE_URL = "https://gitlab.com"
    const val API_URL = "$BASE_URL/api/v4"

    /** A token with these scopes can read the account and its projects, and push over https. */
    const val TOKEN_URL = "$BASE_URL/-/user_settings/personal_access_tokens?name=AntiGem&scopes=read_api,read_user,write_repository"

    data class Account(
        val login: String,
        val id: Long,
        val name: String?,
        val email: String?,
        val commitEmail: String?,
        val avatarUrl: String?,
        val htmlUrl: String,
        val bio: String?,
        val company: String?,
        val location: String?,
        val website: String?,
        val createdAt: String?
    ) {
        /** GitLab's address for commits when the account's email is private (used when no commit email is set). */
        val noreplyEmail: String get() = "$id-$login@users.noreply.gitlab.com"
    }

    data class Repo(
        val fullName: String,
        val name: String,
        val owner: String,
        val description: String?,
        /** "private", "internal" or "public". */
        val visibility: String,
        val isFork: Boolean,
        val isArchived: Boolean,
        val htmlUrl: String,
        val cloneUrl: String,
        val pushedAt: String?,
        val stars: Int
    ) {
        val isPrivate: Boolean get() = visibility != "public"
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** The account of a `/user` response, or null when it isn't the expected JSON. */
    fun parseAccount(body: String): Account? {
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val login = o.str("username") ?: return null
        return Account(
            login = login,
            id = o.num("id") ?: 0,
            name = o.str("name"),
            email = o.str("email"),
            commitEmail = o.str("commit_email"),
            avatarUrl = o.str("avatar_url"),
            htmlUrl = o.str("web_url") ?: "$BASE_URL/$login",
            bio = o.str("bio"),
            company = o.str("organization") ?: o.str("company"),
            location = o.str("location"),
            website = o.str("website_url") ?: o.str("blog"),
            createdAt = o.str("created_at")
        )
    }

    /** The projects of a `/projects` response; bad entries are skipped, a body that isn't an array gives an empty list. */
    fun parseRepos(body: String): List<Repo> {
        val array = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { it as? JsonObject }.mapNotNull(::parseRepo)
    }

    private fun parseRepo(o: JsonObject): Repo? {
        val path = o.str("path_with_namespace")
        val namespace = o.obj("namespace")
        val owner = namespace?.str("full_path") ?: namespace?.str("path")
        val name = o.str("name") ?: o.str("path") ?: path?.substringAfterLast('/') ?: return null
        val fullName = path ?: listOfNotNull(owner, o.str("path") ?: name).joinToString("/")
        return Repo(
            fullName = fullName,
            name = name,
            owner = owner ?: fullName.substringBeforeLast('/', ""),
            description = o.str("description"),
            visibility = o.str("visibility") ?: "private",
            isFork = o["forked_from_project"] is JsonObject,
            isArchived = o.bool("archived") == true,
            htmlUrl = o.str("web_url") ?: "$BASE_URL/$fullName",
            cloneUrl = o.str("http_url_to_repo") ?: "$BASE_URL/$fullName.git",
            pushedAt = o.str("last_activity_at"),
            stars = o.num("star_count")?.toInt() ?: 0
        )
    }

    /** GitLab's own explanation of a failed call ("401 Unauthorized", "404 Project Not Found"), when it sends one. */
    fun errorMessage(body: String): String? {
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val value = o["message"] ?: o["error_description"] ?: o["error"] ?: return null
        val text = when (value) {
            is JsonPrimitive -> value.contentOrNull
            is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString("; ")
            else -> null
        }?.trim()
        return text?.takeIf { it.isNotEmpty() }?.take(300)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
}
