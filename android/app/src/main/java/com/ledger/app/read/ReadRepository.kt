package com.ledger.app.read

import android.content.Context

import com.ledger.app.cloudgroup.CloudSupabaseClient

import io.github.jan.supabase.auth.auth

import io.github.jan.supabase.functions.functions

import io.github.jan.supabase.postgrest.from

import io.github.jan.supabase.postgrest.query.Order

import io.github.jan.supabase.postgrest.query.filter.*

import io.ktor.client.statement.bodyAsText

import kotlinx.serialization.SerialName

import kotlinx.serialization.Serializable

import kotlinx.serialization.encodeToString

import kotlinx.serialization.decodeFromString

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

    @SerialName("has_full_content") val hasFullContent: Boolean = true,

    @SerialName("content_version") val contentVersion: Int = 1,

    @SerialName("display_order") val displayOrder: Int = 0,

    @SerialName("published_at") val publishedAt: String? = null

)

@Serializable

private data class ReadBookFavorite(

    @SerialName("user_id") val userId: String,

    @SerialName("book_id") val bookId: String

)

@Serializable

private data class ReadBookRating(

    @SerialName("user_id") val userId: String,

    @SerialName("book_id") val bookId: String,

    val rating: Int

)

@Serializable

data class ReadBookRatingSummary(

    @SerialName("book_id") val bookId: String,

    @SerialName("average_rating") val averageRating: Double = 0.0,

    @SerialName("rating_count") val ratingCount: Long = 0,

    @SerialName("my_rating") val myRating: Int? = null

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

    suspend fun getPublishedBooks(context: Context): List<ReadBook> {

        val cached = getCachedBooks(context)

        check(client.auth.currentUserOrNull() != null || cached.isNotEmpty()) {

            "Please connect your Ledger Online account to browse the reading library."

        }

        if (!hasOnlineAccount()) return cached

        return try {

            val latest = client.from("read_book_catalogue").select {

                order("display_order", Order.ASCENDING)

                order("published_at", Order.DESCENDING)

            }.decodeList<ReadBook>()

            favoritePrefs(context).edit()

                .putString("published_books_cache", json.encodeToString(latest))

                .apply()

            latest

        } catch (t: Throwable) {

            if (cached.isNotEmpty()) cached else throw t

        }

    }

    private fun getCachedBooks(context: Context): List<ReadBook> =

        favoritePrefs(context).getString("published_books_cache", null)?.let {

            runCatching { json.decodeFromString<List<ReadBook>>(it) }.getOrDefault(emptyList())

        } ?: emptyList()

    private fun favoritePrefs(context: Context) =

        context.getSharedPreferences("read_book_favorites_v1", Context.MODE_PRIVATE)

    fun getCachedFavoriteIds(context: Context): Set<String> {

        val userId = client.auth.currentUserOrNull()?.id ?: return emptySet()

        return favoritePrefs(context).getStringSet("favorites_$userId", emptySet())?.toSet() ?: emptySet()

    }

    private fun saveCachedFavoriteIds(context: Context, userId: String, ids: Set<String>) {

        favoritePrefs(context).edit().putStringSet("favorites_$userId", ids.toSet()).apply()

    }

    suspend fun refreshFavoriteIds(context: Context): Set<String> {

        val userId = client.auth.currentUserOrNull()?.id

            ?: error("Please connect your Ledger Online account to sync favorites.")

        val rows = client.from("read_book_favorites").select {

            filter { eq("user_id", userId) }

        }.decodeList<ReadBookFavorite>()

        val ids = rows.map { it.bookId }.toMutableSet()

        val prefs = favoritePrefs(context)

        val pending = prefs.getStringSet("pending_$userId", emptySet()).orEmpty().toSet()

        pending.forEach { entry ->

            val bookId = entry.removePrefix("remove:")

            if (entry.startsWith("remove:")) ids.remove(bookId) else ids.add(bookId)

        }

        saveCachedFavoriteIds(context, userId, ids)

        pending.forEach { entry ->

            val bookId = entry.removePrefix("remove:")

            runCatching {

                if (entry.startsWith("remove:")) deleteFavoriteRemote(userId, bookId)

                else upsertFavoriteRemote(userId, bookId)

            }.onSuccess {

                val remaining = favoritePrefs(context).getStringSet("pending_$userId", emptySet())

                    .orEmpty().toMutableSet()

                remaining.remove(entry)

                favoritePrefs(context).edit().putStringSet("pending_$userId", remaining).apply()

            }

        }

        return ids

    }

    private suspend fun upsertFavoriteRemote(userId: String, bookId: String) {

        client.from("read_book_favorites").upsert(ReadBookFavorite(userId, bookId))

    }

    private suspend fun deleteFavoriteRemote(userId: String, bookId: String) {

        client.from("read_book_favorites").delete {

            filter {

                eq("user_id", userId)

                eq("book_id", bookId)

            }

        }

    }

    suspend fun setFavorite(context: Context, bookId: String, favorite: Boolean) {

        val userId = client.auth.currentUserOrNull()?.id

            ?: error("Please connect your Ledger Online account to update favorites.")

        val current = getCachedFavoriteIds(context).toMutableSet()

        if (favorite) current.add(bookId) else current.remove(bookId)

        saveCachedFavoriteIds(context, userId, current)

        val entry = if (favorite) bookId else "remove:$bookId"

        val pending = favoritePrefs(context).getStringSet("pending_$userId", emptySet())

            .orEmpty().toMutableSet()

        pending.remove(if (favorite) "remove:$bookId" else bookId)

        pending.add(entry)

        favoritePrefs(context).edit().putStringSet("pending_$userId", pending).apply()

        try {

            if (favorite) upsertFavoriteRemote(userId, bookId) else deleteFavoriteRemote(userId, bookId)

            pending.remove(entry)

            favoritePrefs(context).edit().putStringSet("pending_$userId", pending).apply()

        } catch (t: Throwable) {

            throw t

        }

    }

    suspend fun getBookRatingSummaries(): List<ReadBookRatingSummary> {
        return client.from("read_book_rating_summary").select().decodeList<ReadBookRatingSummary>()
    }

    suspend fun getBookRatingSummary(bookId: String): ReadBookRatingSummary? {

        require(bookId.isNotBlank()) { "Invalid book selection." }

        return client.from("read_book_rating_summary").select {

            filter { eq("book_id", bookId) }

        }.decodeList<ReadBookRatingSummary>().firstOrNull()

    }

    suspend fun setBookRating(bookId: String, rating: Int) {

        require(bookId.isNotBlank()) { "Invalid book selection." }

        require(rating in 1..5) { "Rating must be between 1 and 5 stars." }

        val userId = client.auth.currentUserOrNull()?.id

            ?: error("Please connect your Ledger Online account to rate a book.")

        client.from("read_book_ratings").upsert(ReadBookRating(userId, bookId, rating))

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
