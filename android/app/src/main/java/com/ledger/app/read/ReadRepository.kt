package com.ledger.app.read

import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class ReadBook(
    val id: String,
    val title: String,
    val author: String,
    val description: String = "",
    val category: String = "General",
    val language: String = "en",
    @SerialName("cover_path") val coverPath: String? = null,
    @SerialName("content_version") val contentVersion: Int = 1,
    @SerialName("display_order") val displayOrder: Int = 0,
    @SerialName("published_at") val publishedAt: String? = null
)

@Serializable
private data class ReadAccessResponse(
    @SerialName("signed_url") val signedUrl: String? = null,
    val error: String? = null,
    @SerialName("premium_required") val premiumRequired: Boolean = false
)

/** Catalogue metadata is read from the safe view; private EPUB paths are never exposed. */
class ReadRepository {
    private val client = CloudSupabaseClient.client
    private val json = Json { ignoreUnknownKeys = true }

    fun hasOnlineAccount(): Boolean = client.auth.currentUserOrNull() != null

    suspend fun getPublishedBooks(): List<ReadBook> {
        check(client.auth.currentUserOrNull() != null) {
            "Please connect your Ledger Online account to browse the reading library."
        }
        return client.from("read_book_catalogue").select {
            order("display_order", Order.ASCENDING)
            order("published_at", Order.DESCENDING)
        }.decodeList<ReadBook>()
    }

    suspend fun getSampleEpubUrl(bookId: String): String = requestEpubUrl("read-book-sample", bookId)

    suspend fun getFullEpubUrl(bookId: String): String = requestEpubUrl("read-book-full", bookId)

    suspend fun getCoverUrl(bookId: String): String = requestEpubUrl("read-book-cover", bookId)

    private suspend fun requestEpubUrl(functionName: String, bookId: String): String {
        check(client.auth.currentUserOrNull() != null) { "Please sign in to your Ledger Online account." }
        require(bookId.isNotBlank()) { "Invalid book selection." }
        val response = client.functions.invoke(functionName, buildJsonObject { put("book_id", bookId) })
        val responseText = response.bodyAsText()
        val access = runCatching { json.decodeFromString<ReadAccessResponse>(responseText) }
            .getOrElse { error("The server returned an unreadable response: ${it.message}") }
        if (response.status.value !in 200..299 || access.error != null) {
            error(access.error ?: "Book access request failed (HTTP ${response.status.value}).")
        }
        val signedUrl = access.signedUrl ?: error("The server did not return a book link.")
        require(signedUrl.startsWith("https://")) { "The server returned an invalid book link." }
        return signedUrl
    }
}
