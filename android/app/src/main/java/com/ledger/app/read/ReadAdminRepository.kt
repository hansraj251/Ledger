package com.ledger.app.read

import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class ReadAdminBook(
    val id: String,
    val title: String,
    val author: String,
    val description: String = "",
    val category: String = "General",
    val language: String = "en",
    @SerialName("cover_path") val coverPath: String? = null,
    @SerialName("full_epub_path") val fullEpubPath: String? = null,
    @SerialName("sample_epub_path") val sampleEpubPath: String,
    val status: String = "draft",
    @SerialName("display_order") val displayOrder: Int = 0,
    @SerialName("content_version") val contentVersion: Int = 1
)

@Serializable
data class ReadStorageAsset(
    val path: String,
    val name: String,
    val kind: String = ""
)

@Serializable
private data class AdminActionResponse(
    val path: String? = null,
    @SerialName("signed_url") val signedUrl: String? = null,
    @SerialName("book_id") val bookId: String? = null,
    val message: String? = null,
    val error: String? = null,
    val details: String? = null,
    val books: List<ReadAdminBook> = emptyList(),
    val assets: List<ReadStorageAsset> = emptyList(),
    val covers: List<ReadStorageAsset> = emptyList()
)

class ReadAdminRepository {
    private val client = CloudSupabaseClient.client
    private val json = Json { ignoreUnknownKeys = true }

    fun hasOnlineAccount(): Boolean = client.auth.currentUserOrNull() != null

    suspend fun isAdmin(): Boolean {
        if (client.auth.currentUserOrNull() == null) return false
        return runCatching { client.postgrest.rpc("is_property_admin").decodeAs<Boolean>() }.getOrDefault(false)
    }

    suspend fun listBooks(): List<ReadAdminBook> = invoke("list_books").books

    suspend fun listAssets(): Pair<List<ReadStorageAsset>, List<ReadStorageAsset>> {
        val response = invoke("list_assets")
        return response.assets to response.covers
    }

    suspend fun getCoverUrl(path: String): String {
        require(path.startsWith("covers/")) { "Invalid cover path." }
        return invoke("cover_url", buildJsonObject { put("path", path) }).signedUrl
            ?: error("The server did not return a cover preview link.")
    }

    suspend fun saveBook(
        bookId: String?, title: String, author: String, description: String,
        category: String, language: String, fullPath: String?, samplePath: String, coverPath: String?
    ): String {
        val response = invoke("save_book", buildJsonObject {
            bookId?.let { put("book_id", it) }
            put("title", title.trim())
            put("author", author.trim())
            put("description", description.trim())
            put("category", category.trim().ifBlank { "General" })
            put("language", language.trim().ifBlank { "en" })
            if (fullPath.isNullOrBlank()) put("full_epub_path", kotlinx.serialization.json.JsonNull) else put("full_epub_path", fullPath)
            put("sample_epub_path", samplePath)
            coverPath?.let { put("cover_path", it) }
        })
        return response.bookId ?: bookId ?: error("The server did not return a book ID.")
    }

    suspend fun setPublished(bookId: String, published: Boolean) {
        invoke(if (published) "publish" else "unpublish", buildJsonObject { put("book_id", bookId) })
    }

    suspend fun deleteBook(bookId: String) {
        invoke("delete_book", buildJsonObject { put("book_id", bookId) })
    }

    private suspend fun invoke(
        action: String,
        payload: kotlinx.serialization.json.JsonObject = buildJsonObject {}
    ): AdminActionResponse {
        check(client.auth.currentUserOrNull() != null) { "Please sign in to your Ledger Online account." }
        val body = buildJsonObject {
            put("action", action)
            payload.forEach { (key, value) -> put(key, value) }
        }
        val response = client.functions.invoke("read-admin-manage", body)
        val text = response.bodyAsText()
        val decoded = runCatching { json.decodeFromString<AdminActionResponse>(text) }
            .getOrElse { error("Admin response could not be parsed: ${it.message}. ${text.take(500)}") }
        if (response.status.value !in 200..299 || decoded.error != null) {
            error(buildString {
                append(decoded.error ?: "Admin request failed (HTTP ${response.status.value}).")
                decoded.details?.let { append("\\nDetails: ").append(it) }
            })
        }
        return decoded
    }
}
