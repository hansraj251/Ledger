package com.ledger.app.service

import android.content.Context
import android.net.Uri
import android.content.SharedPreferences
import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.*
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import kotlin.time.Duration.Companion.minutes


/**
 * Accepts one HTTPS YouTube URL per line and returns at most five validated video IDs.
 * Only exact YouTube hosts are accepted; arbitrary URLs and embed HTML are rejected.
 */
fun parseYouTubeVideoIds(raw: String?): List<String> {
    val links = raw.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    require(links.size <= 5) { "You can add up to 5 YouTube videos." }
    val ids = links.map { link ->
        val uri = runCatching { Uri.parse(link) }.getOrNull()
            ?: error("Enter a valid YouTube video link.")
        val host = uri.host?.lowercase()
        require(uri.scheme?.equals("https", ignoreCase = true) == true &&
            uri.port == -1 &&
            uri.authority?.contains('@') != true &&
            host != null &&
            host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be", "www.youtu.be")
        ) { "Only HTTPS YouTube video links are accepted." }

        val segments = uri.pathSegments
        val id = when {
            host == "youtu.be" || host == "www.youtu.be" -> segments.firstOrNull()
            segments.firstOrNull() == "watch" -> uri.getQueryParameter("v")
            segments.firstOrNull()?.let { it in setOf("shorts", "embed", "live") } == true -> segments.getOrNull(1)
            else -> null
        }
        require(!id.isNullOrBlank() && id.matches(Regex("^[A-Za-z0-9_-]{11}$"))) {
            "The YouTube link does not contain a valid video ID."
        }
        id
    }
    require(ids.distinct().size == ids.size) { "Duplicate YouTube video links are not allowed." }
    return ids
}

data class CachedPublicServicePhoto(
    val url: String,
    val storagePath: String,
    val cacheKey: String,
    val fetchedAt: Long
)

@Serializable
private data class CachedServicePhoto(
    val image: ServiceImage,
    val signedUrl: String
)

class ServiceRepository {
    private val photoCachePrefsName = "service_photo_manager_cache_v1"
    private val photoCacheJson = Json { ignoreUnknownKeys = true }

    fun getCachedMyServiceImages(
        context: Context,
        serviceId: String
    ): List<Pair<ServiceImage, String>> {
        val raw = context.getSharedPreferences(photoCachePrefsName, Context.MODE_PRIVATE)
            .getString(serviceId, null) ?: return emptyList()
        return runCatching {
            photoCacheJson.decodeFromString<List<CachedServicePhoto>>(raw)
                .map { it.image to it.signedUrl }
                .sortedWith(compareByDescending<Pair<ServiceImage, String>> { it.first.isCover }
                    .thenBy { it.first.displayOrder })
        }.getOrDefault(emptyList())
    }

    suspend fun refreshMyServiceImages(
        context: Context,
        serviceId: String
    ): List<Pair<ServiceImage, String>> {
        val fresh = getMyServiceImages(serviceId)
        val encoded = photoCacheJson.encodeToString(
            fresh.map { (image, signedUrl) -> CachedServicePhoto(image, signedUrl) }
        )
        context.getSharedPreferences(photoCachePrefsName, Context.MODE_PRIVATE)
            .edit().putString(serviceId, encoded).apply()
        return fresh
    }
    private val client = CloudSupabaseClient.client
    private val cacheJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listingCacheMaxAgeMs = 7L * 24L * 60L * 60L * 1000L
    private val photoUrlRefreshAfterMs = 45L * 60L * 1000L

    private fun cachePrefs(context: Context): SharedPreferences =
        context.getSharedPreferences("service_marketplace_cache_v1", Context.MODE_PRIVATE)

    private fun stableCacheId(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    fun getCachedPublicListings(context: Context, cacheKey: String): List<ServiceListing>? {
        val prefs = cachePrefs(context)
        val key = "listings_${stableCacheId(cacheKey)}"
        val savedAt = prefs.getLong("${key}_at", 0L)
        val payload = prefs.getString(key, null) ?: return null
        if (savedAt <= 0L || System.currentTimeMillis() - savedAt > listingCacheMaxAgeMs) return null
        return runCatching { cacheJson.decodeFromString<List<ServiceListing>>(payload) }.getOrNull()
    }

    fun saveCachedPublicListings(context: Context, cacheKey: String, listings: List<ServiceListing>) {
        val prefs = cachePrefs(context)
        val key = "listings_${stableCacheId(cacheKey)}"
        runCatching { cacheJson.encodeToString(listings) }.onSuccess { payload ->
            prefs.edit().putString(key, payload).putLong("${key}_at", System.currentTimeMillis()).apply()
        }
    }

    fun getCachedPublicPhoto(context: Context, serviceId: String): CachedPublicServicePhoto? {
        val prefs = cachePrefs(context)
        val prefix = "photo_${stableCacheId(serviceId)}"
        val url = prefs.getString("${prefix}_url", null) ?: return null
        val path = prefs.getString("${prefix}_path", null) ?: return null
        val fetchedAt = prefs.getLong("${prefix}_at", 0L)
        if (fetchedAt <= 0L) return null
        return CachedPublicServicePhoto(url, path, "service-photo:$serviceId:$path", fetchedAt)
    }

    suspend fun refreshPublicPhoto(context: Context, serviceId: String): CachedPublicServicePhoto? {
        val cached = getCachedPublicPhoto(context, serviceId)
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < photoUrlRefreshAfterMs) return cached
        val first = getPublicImages(serviceId).firstOrNull() ?: return cached
        val image = first.first
        val photo = CachedPublicServicePhoto(
            url = first.second,
            storagePath = image.storagePath,
            cacheKey = "service-photo:$serviceId:${image.storagePath}",
            fetchedAt = System.currentTimeMillis()
        )
        val prefix = "photo_${stableCacheId(serviceId)}"
        cachePrefs(context).edit()
            .putString("${prefix}_url", photo.url)
            .putString("${prefix}_path", photo.storagePath)
            .putLong("${prefix}_at", photo.fetchedAt)
            .apply()
        return photo
    }

    suspend fun getCategories(): List<ServiceCategory> =
        client.from("service_categories").select {
            filter { eq("is_active", true) }
            order("sort_order", Order.ASCENDING)
        }.decodeList()

    suspend fun getMyBusinesses(): List<ServiceBusiness> {
        requireSignedIn()
        return client.from("service_my_businesses").select()
            .decodeList<ServiceBusiness>().sortedByDescending { it.createdAt.orEmpty() }
    }

    suspend fun getPublicListings(
        search: String = "",
        state: String = "",
        city: String = "",
        category: String? = null,
        limit: Int = 40
    ): List<ServiceListing> {
        return client.from("service_public_listings").select {
            filter {
                if (search.isNotBlank()) or {
                    ilike("service_name", "%${search.trim()}%")
                    ilike("description", "%${search.trim()}%")
                    ilike("business_name", "%${search.trim()}%")
                }
                if (state.isNotBlank()) ilike("state", "%${state.trim()}%")
                if (city.isNotBlank()) ilike("city", "%${city.trim()}%")
                if (!category.isNullOrBlank()) eq("category_slug", category)
            }
            order("created_at", Order.DESCENDING)
            limit(limit.toLong())
        }.decodeList<ServiceListing>()
    }

    suspend fun getPublicListing(serviceId: String): ServiceListing? {
        val publicListing = client.from("service_public_listings").select {
            filter { eq("id", serviceId) }
            limit(1)
        }.decodeList<ServiceListing>().firstOrNull()
        return publicListing ?: runCatching { getMyListing(serviceId) }.getOrNull()
    }

    suspend fun getMyListing(serviceId: String): ServiceListing? {
        requireSignedIn()
        return client.from("service_my_listings").select {
            filter { eq("id", serviceId) }
            limit(1)
        }.decodeList<ServiceListing>().firstOrNull()
    }

    suspend fun getNearbyListings(
        latitude: Double,
        longitude: Double,
        radiusKm: Double = 25.0,
        category: String? = null
    ): List<ServiceListing> =
        client.postgrest.rpc(
            "service_search_nearby",
            buildJsonObject {
                put("p_latitude", latitude)
                put("p_longitude", longitude)
                put("p_radius_km", radiusKm)
                put("p_category_slug", category?.let(::JsonPrimitive) ?: JsonNull)
            }
        ).decodeList<NearbyServiceListing>().map { it.toServiceListing() }

    suspend fun getPublicImages(serviceId: String): List<Pair<ServiceImage, String>> {
        val images = client.from("service_public_images").select {
            filter { eq("service_id", serviceId) }
            order("display_order", Order.ASCENDING)
        }.decodeList<ServiceImage>().sortedWith(
            compareByDescending<ServiceImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { it to client.storage.from("service-images").createSignedUrl(it.storagePath, 60.minutes) }
    }

    suspend fun getMyListings(): List<ServiceListing> {
        requireSignedIn()
        return client.from("service_my_listings").select()
            .decodeList<ServiceListing>().sortedByDescending { it.createdAt.orEmpty() }
    }

    suspend fun createBusinessAndSubmit(
        businessName: String,
        description: String,
        businessType: String?,
        website: String?
    ): String {
        val userId = requireSignedIn()

        require(businessName.trim().length in 2..120) {
            "Business name must be 2–120 characters."
        }
        require(description.trim().length in 20..3000) {
            "Business description must be 20–3000 characters."
        }
        require(
            website.isNullOrBlank() ||
                website.trim().matches(Regex("(?i)^https?://[^\\s]+$"))
        ) {
            "Website must start with http:// or https://."
        }

        val id = UUID.randomUUID().toString()

        client.from("service_businesses").insert(buildJsonObject {
            put("id", id)
            put("owner_user_id", userId)
            put("business_name", businessName.trim())
            put("business_description", description.trim())
            put(
                "business_type",
                businessType?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull
            )
            put(
                "website_url",
                website?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull
            )
        })

        return id
    }

    suspend fun createServiceAndSubmit(
        context: Context,
        businessId: String,
        categorySlug: String,
        serviceName: String,
        description: String,
        pricingType: String,
        price: Double?,
        priceUnit: String?,
        serviceMode: String,
        state: String,
        city: String,
        locality: String?,
        serviceRadiusKm: Double?,
        latitude: Double?,
        longitude: Double?,
        photos: List<Uri>,
        youtubeVideoLinks: String? = null
    ): String {
        val userId = requireSignedIn()
        val youtubeVideoIds = parseYouTubeVideoIds(youtubeVideoLinks)
        require(photos.isNotEmpty()) { "At least one service photo is required." }
        require(photos.size <= 10) { "You can upload up to 10 service photos." }
        require(serviceName.trim().length in 3..120) { "Service name must be 3–120 characters." }
        require(description.trim().length in 20..5000) { "Description must be 20–5000 characters." }
        require(state.trim().length in 2..80 && city.trim().length in 2..100) { "Enter a valid state and city." }
        require(pricingType == "quote" || (price != null && price >= 0.0)) { "Enter a valid service price." }
        require(pricingType != "per_unit" || !priceUnit.isNullOrBlank()) { "Enter the price unit." }
        require(serviceMode == "online" || (latitude != null && longitude != null)) {
            "Select the business/service location for in-person services."
        }
        require(serviceMode !in listOf("at_customer", "both") || (serviceRadiusKm != null && serviceRadiusKm > 0)) {
            "Enter the customer-visit service radius."
        }

        val serviceId = UUID.randomUUID().toString()
        client.from("service_listings").insert(buildJsonObject {
            put("id", serviceId)
            put("business_id", businessId)
            put("owner_user_id", userId)
            put("category_slug", categorySlug)
            put("service_name", serviceName.trim())
            put("description", description.trim())
            put("pricing_type", pricingType)
            put("price", price?.let(::JsonPrimitive) ?: JsonNull)
            put("price_unit", priceUnit?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull)
            put("currency_code", "INR")
            put("service_mode", serviceMode)
            put("country", "India")
            put("state", state.trim())
            put("city", city.trim())
            put("locality", locality?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull)
            put("service_radius_km", serviceRadiusKm?.let(::JsonPrimitive) ?: JsonNull)
            put("latitude", latitude?.let(::JsonPrimitive) ?: JsonNull)
            put("longitude", longitude?.let(::JsonPrimitive) ?: JsonNull)
            put("youtube_video_ids", buildJsonArray { youtubeVideoIds.forEach { add(JsonPrimitive(it)) } })
            put("status", "draft")
        })

        photos.forEachIndexed { index, uri ->
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val extension = when (mime.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                else -> error("Only JPG, PNG and WebP photos are supported.")
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected service photo.")
            require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) {
                "Each service photo must be 10 MB or smaller."
            }
            val path = "$serviceId/${UUID.randomUUID()}.$extension"
            client.storage.from("service-images").upload(path, bytes) {
                upsert = false
                contentType = ContentType.parse(mime)
            }
            try {
                client.from("service_images").insert(buildJsonObject {
                    put("service_id", serviceId)
                    put("storage_path", path)
                    put("display_order", index)
                    put("is_cover", index == 0)
                })
            } catch (error: Throwable) {
                runCatching { client.storage.from("service-images").delete(listOf(path)) }
                throw error
            }
        }

        client.postgrest.rpc("service_submit_for_review", buildJsonObject { put("p_id", serviceId) })
        return serviceId
    }

    suspend fun resubmitService(serviceId: String) {
        client.postgrest.rpc(
            "service_submit_for_review",
            buildJsonObject { put("p_id", serviceId) }
        )
    }



    suspend fun getMyServiceImages(serviceId: String): List<Pair<ServiceImage, String>> {
        requireSignedIn()
        val images = client.from("service_images").select {
            filter { eq("service_id", serviceId) }
            order("display_order", Order.ASCENDING)
        }.decodeList<ServiceImage>().sortedWith(
            compareByDescending<ServiceImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { image ->
            image to client.storage.from("service-images")
                .createSignedUrl(image.storagePath, 60.minutes)
        }
    }

    suspend fun addServicePhotos(context: Context, serviceId: String, photos: List<Uri>) {
        requireSignedIn()
        require(photos.isNotEmpty()) { "Select at least one photo." }
        val existing = client.from("service_images").select {
            filter { eq("service_id", serviceId) }
        }.decodeList<ServiceImage>()
        require(existing.size + photos.size <= 10) { "A service can have up to 10 photos." }
        var nextOrder = (existing.maxOfOrNull { it.displayOrder } ?: -1) + 1
        photos.forEach { uri ->
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val extension = when (mime.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                else -> error("Only JPG, PNG and WebP photos are supported.")
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected service photo.")
            require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) {
                "Each service photo must be 10 MB or smaller."
            }
            val path = "$serviceId/${UUID.randomUUID()}.$extension"
            client.storage.from("service-images").upload(path, bytes) {
                upsert = false
                contentType = ContentType.parse(mime)
            }
            try {
                client.from("service_images").insert(buildJsonObject {
                    put("service_id", serviceId)
                    put("storage_path", path)
                    put("display_order", nextOrder++)
                    put("is_cover", existing.isEmpty() && nextOrder == 1)
                })
            } catch (error: Throwable) {
                runCatching { client.storage.from("service-images").delete(listOf(path)) }
                throw error
            }
        }
    }

    suspend fun removeServicePhoto(serviceId: String, image: ServiceImage) {
        requireSignedIn()
        val imageId = image.id ?: error("Service photo ID is missing.")
        val current = client.from("service_images").select {
            filter { eq("service_id", serviceId) }
        }.decodeList<ServiceImage>()
        require(current.size > 1) { "A service must keep at least one photo." }
        require(current.any { it.id == imageId && it.storagePath == image.storagePath }) {
            "This photo does not belong to the selected service."
        }
        if (image.isCover) {
            val replacement = current.first { it.id != imageId }
            client.from("service_images").update(buildJsonObject { put("is_cover", false) }) {
                filter { eq("id", imageId); eq("service_id", serviceId) }
            }
            client.from("service_images").update(buildJsonObject { put("is_cover", true) }) {
                filter { eq("id", replacement.id ?: error("Replacement photo ID is missing")) }
            }
        }
        client.from("service_images").delete {
            filter { eq("id", imageId); eq("service_id", serviceId) }
        }
        // Metadata removal requeues an active listing before Storage deletion,
        // so the existing owner-only Storage delete policy remains authoritative.
        client.storage.from("service-images").delete(listOf(image.storagePath))
    }

    suspend fun updateBusinessDetails(
        businessId: String,
        businessName: String,
        description: String,
        businessType: String?,
        website: String?
    ) {
        requireSignedIn()

        require(businessName.trim().length in 2..120) {
            "Business name must be 2–120 characters."
        }
        require(description.trim().length in 20..3000) {
            "Business description must be 20–3000 characters."
        }
        require(
            website.isNullOrBlank() ||
                website.trim().matches(Regex("(?i)^https?://[^\\s]+$"))
        ) {
            "Website must start with http:// or https://."
        }

        client.from("service_businesses").update(buildJsonObject {
            put("business_name", businessName.trim())
            put("business_description", description.trim())
            put(
                "business_type",
                businessType?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull
            )
            put(
                "website_url",
                website?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull
            )
        }) {
            filter { eq("id", businessId) }
        }
    }

    suspend fun updateServiceDetails(
        serviceId: String,
        categorySlug: String,
        serviceName: String,
        description: String,
        pricingType: String,
        price: Double?,
        priceUnit: String?,
        serviceMode: String,
        state: String,
        city: String,
        locality: String?,
        serviceRadiusKm: Double?,
        latitude: Double?,
        longitude: Double?,
        youtubeVideoLinks: String? = null
    ) {
        requireSignedIn()
        val youtubeVideoIds = parseYouTubeVideoIds(youtubeVideoLinks)
        require((latitude == null) == (longitude == null)) { "Location coordinates are incomplete." }
        require(serviceMode == "online" || (latitude != null && longitude != null)) {
            "Select the service location for in-person services."
        }
        require(serviceName.trim().length in 3..120) { "Service name must be 3–120 characters." }
        require(description.trim().length in 20..5000) { "Description must be 20–5000 characters." }
        require(pricingType in setOf("fixed", "starting_from", "per_unit", "quote")) {
            "Select a valid pricing type."
        }
        require(pricingType == "quote" || (price != null && price >= 0.0)) { "Enter a valid service price." }
        require(pricingType != "per_unit" || !priceUnit.isNullOrBlank()) { "Enter the price unit." }
        require(serviceMode in setOf("at_business", "at_customer", "both", "online")) {
            "Select a valid service mode."
        }
        require(state.trim().length in 2..80 && city.trim().length in 2..100) { "Enter a valid state and city." }
        require(serviceMode !in listOf("at_customer", "both") || (serviceRadiusKm != null && serviceRadiusKm > 0)) {
            "Enter the customer-visit service radius."
        }
        client.from("service_listings").update(buildJsonObject {
            put("category_slug", categorySlug)
            put("service_name", serviceName.trim())
            put("description", description.trim())
            put("pricing_type", pricingType)
            put("price", price?.let(::JsonPrimitive) ?: JsonNull)
            put("price_unit", priceUnit?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull)
            put("service_mode", serviceMode)
            put("state", state.trim())
            put("city", city.trim())
            put("locality", locality?.trim()?.takeIf(String::isNotEmpty)?.let(::JsonPrimitive) ?: JsonNull)
            put("service_radius_km", serviceRadiusKm?.let(::JsonPrimitive) ?: JsonNull)
            put("latitude", latitude?.let(::JsonPrimitive) ?: JsonNull)
            put("longitude", longitude?.let(::JsonPrimitive) ?: JsonNull)
            put("youtube_video_ids", buildJsonArray { youtubeVideoIds.forEach { add(JsonPrimitive(it)) } })
        }) {
            filter { eq("id", serviceId) }
        }
    }

    suspend fun deleteBusiness(businessId: String) {
        requireSignedIn()
        val response = client.functions.invoke(
            "service-delete-business",
            buildJsonObject { put("business_id", businessId) }
        )
        check(response.status.value in 200..299) {
            "Business deletion request failed with HTTP ${response.status.value}."
        }
    }

    suspend fun deleteService(serviceId: String) {
        requireSignedIn()
        client.postgrest.rpc(
            "service_owner_delete_listing",
            buildJsonObject { put("p_id", serviceId) }
        ).decodeAs<Boolean>()
    }

    suspend fun isServiceAdmin(): Boolean =
        client.postgrest.rpc("is_service_admin").decodeAs<Boolean>()

    suspend fun getAdminListings(): List<ServiceListing> {
        requireSignedIn()
        return client.from("service_admin_listings").select {
            filter { eq("status", "pending_approval") }
            order("created_at", Order.ASCENDING)
        }.decodeList()
    }

    suspend fun getAdminImages(serviceId: String): List<Pair<ServiceImage, String>> {
        val images = client.from("service_images").select {
            filter { eq("service_id", serviceId) }
        }.decodeList<ServiceImage>().sortedWith(
            compareByDescending<ServiceImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { it to client.storage.from("service-images").createSignedUrl(it.storagePath, 60.minutes) }
    }

    suspend fun reviewService(id: String, approve: Boolean, reason: String? = null) {
        client.postgrest.rpc("service_admin_review_listing", buildJsonObject {
            put("p_id", id)
            put("p_decision", if (approve) "approve" else "reject")
            put("p_reason", reason?.let(::JsonPrimitive) ?: JsonNull)
        })
    }

    suspend fun getServiceLocation(serviceId: String): ServiceLocation? =
        client.postgrest.rpc(
            "service_get_location",
            buildJsonObject { put("p_service_id", serviceId) }
        ).decodeList<ServiceLocation>().firstOrNull()

    suspend fun registerServiceView(serviceId: String): Long =
        client.postgrest.rpc(
            "service_register_view",
            buildJsonObject { put("p_service_id", serviceId) }
        ).decodeAs<Long>()

    suspend fun getServiceReviews(serviceId: String): List<ServiceReview> =
        client.from("service_public_reviews").select {
            filter { eq("service_id", serviceId) }
            order("created_at", Order.DESCENDING)
            limit(30)
        }.decodeList()

    suspend fun getServiceReviewSummary(serviceId: String): ServiceReviewSummary? =
        client.from("service_public_review_summary").select {
            filter { eq("service_id", serviceId) }
            limit(1)
        }.decodeList<ServiceReviewSummary>().firstOrNull()

    suspend fun getServiceReviewContext(serviceId: String): ServiceReviewContext {
        requireSignedIn()
        return client.postgrest.rpc(
            "service_get_review_context",
            buildJsonObject { put("p_service_id", serviceId) }
        ).decodeAs<ServiceReviewContext>()
    }

    suspend fun submitServiceReview(serviceId: String, rating: Int, review: String) {
        requireSignedIn()
        client.postgrest.rpc(
            "service_submit_review",
            buildJsonObject {
                put("p_service_id", serviceId)
                put("p_rating", rating)
                put("p_review", review.trim())
            }
        ).decodeAs<Boolean>()
    }

    suspend fun openServiceChat(serviceId: String): String {
        requireSignedIn()
        return client.postgrest.rpc(
            "service_open_chat",
            buildJsonObject { put("p_service_id", serviceId) }
        ).decodeAs<String>()
    }

    private fun requireSignedIn(): String =
        client.auth.currentUserOrNull()?.id ?: error("Please sign in to Ledger Online.")
}
