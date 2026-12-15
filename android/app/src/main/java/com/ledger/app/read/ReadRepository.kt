package com.ledger.app.read

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap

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

    private val coverLocks = ConcurrentHashMap<String, Mutex>()
    private val coverMemoryCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val catalogueRefreshIntervalMs = 15 * 60 * 1000L
    private val favoritesRefreshIntervalMs = 15 * 60 * 1000L

    fun hasOnlineAccount(): Boolean = client.auth.currentUserOrNull() != null

    /** Returns the last locally stored catalogue without making a network request. */
    fun getCachedPublishedBooks(context: Context): List<ReadBook> = getCachedBooks(context)

    /** Fetches the latest catalogue in the background and persists the new snapshot. */
    suspend fun refreshPublishedBooks(
        context: Context,
        force: Boolean = false
    ): List<ReadBook> {
        val cached = getCachedBooks(context)
        check(hasOnlineAccount() || cached.isNotEmpty()) {
            "Please connect your Ledger Online account to browse the reading library."
        }
        if (!hasOnlineAccount()) return cached

        val prefs = favoritePrefs(context)
        val lastRefresh = prefs.getLong("published_books_last_refresh", 0L)
        val cacheIsFresh = cached.isNotEmpty() &&
            System.currentTimeMillis() - lastRefresh < catalogueRefreshIntervalMs
        if (!force && cacheIsFresh) return cached

        val latest = client.from("read_book_catalogue").select {
            order("display_order", Order.ASCENDING)
            order("published_at", Order.DESCENDING)
        }.decodeList<ReadBook>()

        prefs.edit()
            .putString("published_books_cache", json.encodeToString(latest))
            .putLong("published_books_last_refresh", System.currentTimeMillis())
            .apply()
        return latest
    }

    /**
     * Persistent disk + small memory cache. Per-cover mutex prevents duplicate signed-URL
     * requests when LazyColumn items are composed concurrently or rapidly recycled.
     */
    suspend fun getCachedCoverBitmap(context: Context, book: ReadBook): Bitmap? =
        withContext(Dispatchers.IO) {
            val coverPath = book.coverPath?.takeIf { it.isNotBlank() } ?: return@withContext null
            val key = java.security.MessageDigest.getInstance("SHA-256")
                .digest("${book.id}|$coverPath".toByteArray())
                .joinToString("") { "%02x".format(it) }

            synchronized(coverMemoryCache) {
                coverMemoryCache.get(key)
            }?.let { return@withContext it }

            val lock = coverLocks.computeIfAbsent(key) { Mutex() }
            lock.lock()
            try {
                synchronized(coverMemoryCache) {
                    coverMemoryCache.get(key)
                }?.let { return@withContext it }

                // Persistent internal storage: unlike cacheDir, Android does not
                // routinely evict these files under storage pressure.
                val directory = File(context.filesDir, "read_book_covers").apply { mkdirs() }
                val cachedFile = File(directory, "$key.img")

                if (cachedFile.exists() && cachedFile.length() > 0L) {
                    BitmapFactory.decodeFile(cachedFile.absolutePath)?.let { bitmap ->
                        synchronized(coverMemoryCache) { coverMemoryCache.put(key, bitmap) }
                        return@withContext bitmap
                    }
                    cachedFile.delete()
                }

                val tempFile = File(directory, "$key.tmp")
                try {
                    val signedUrl = getCoverUrl(book.id)
                    val connection = (URL(signedUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        instanceFollowRedirects = true
                    }
                    try {
                        val responseCode = connection.responseCode
                        check(responseCode in 200..299) {
                            "Cover download failed (HTTP $responseCode)."
                        }
                        connection.inputStream.use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                    } finally {
                        connection.disconnect()
                    }
                    if (!tempFile.renameTo(cachedFile)) {
                        tempFile.copyTo(cachedFile, overwrite = true)
                        tempFile.delete()
                    }
                    BitmapFactory.decodeFile(cachedFile.absolutePath)?.also { bitmap ->
                        synchronized(coverMemoryCache) { coverMemoryCache.put(key, bitmap) }
                    }
                } catch (_: Throwable) {
                    tempFile.delete()
                    null
                }
            } finally {
                lock.unlock()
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

        val prefs = favoritePrefs(context)
        val cachedIds = getCachedFavoriteIds(context)
        val pendingBeforeSync = prefs.getStringSet("pending_$userId", emptySet()).orEmpty()
        val lastRefresh = prefs.getLong("favorites_last_refresh_$userId", 0L)
        val cacheIsFresh = System.currentTimeMillis() - lastRefresh < favoritesRefreshIntervalMs
        if (pendingBeforeSync.isEmpty() && cacheIsFresh) return cachedIds

        val rows = client.from("read_book_favorites").select {
            filter { eq("user_id", userId) }
        }.decodeList<ReadBookFavorite>()

        val ids = rows.map { it.bookId }.toMutableSet()

        val pending = prefs.getStringSet("pending_$userId", emptySet()).orEmpty().toSet()

        pending.forEach { entry ->

            val bookId = entry.removePrefix("remove:")

            if (entry.startsWith("remove:")) ids.remove(bookId) else ids.add(bookId)

        }

        saveCachedFavoriteIds(context, userId, ids)
        prefs.edit().putLong("favorites_last_refresh_$userId", System.currentTimeMillis()).apply()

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
