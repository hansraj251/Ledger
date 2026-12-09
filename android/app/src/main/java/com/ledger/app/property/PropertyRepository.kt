package com.ledger.app.property

import android.content.Context
import android.net.Uri
import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.filter.*
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration.Companion.minutes

@Serializable
data class PublicPropertyImage(
    @kotlinx.serialization.SerialName("property_id") val propertyId: String,
    @kotlinx.serialization.SerialName("storage_path") val storagePath: String,
    @kotlinx.serialization.SerialName("display_order") val displayOrder: Int,
    @kotlinx.serialization.SerialName("is_cover") val isCover: Boolean,
    val id: String? = null,
    @kotlinx.serialization.SerialName("created_at") val createdAt: String? = null
)

/** Reads public projections and writes only through the marketplace's RLS/RPC contract. */
class PropertyRepository {
    private val client = CloudSupabaseClient.client

    private companion object {
        private const val PUBLIC_LISTING_CACHE_TTL_MS = 60_000L
        private const val ACCOUNT_CACHE_TTL_MS = 30_000L
        private const val ADMIN_CACHE_TTL_MS = 30_000L
        private const val NOTIFICATION_CACHE_TTL_MS = 20_000L
        // Signed URLs are issued for 60 minutes; stop reusing them after 50 minutes.
        private const val SIGNED_IMAGE_CACHE_TTL_MS = 50 * 60_000L
        private const val PUBLIC_LISTING_CACHE_MAX_PAGES = 80

        private data class CacheEntry<T>(val value: T, val cachedAt: Long)

        private val publicDetailCache = LinkedHashMap<String, CacheEntry<PublicPropertyListing?>>(64, 0.75f, true)
        private val publicImageCache = LinkedHashMap<String, CacheEntry<List<Pair<PublicPropertyImage, String>>>>(64, 0.75f, true)
        private val ownerImageCache = LinkedHashMap<String, CacheEntry<List<Pair<PublicPropertyImage, String>>>>(64, 0.75f, true)
        private val ownedPropertyCache = LinkedHashMap<String, CacheEntry<PropertyAdminListing>>(64, 0.75f, true)
        private val favoriteCache = LinkedHashMap<String, CacheEntry<Boolean>>(128, 0.75f, true)
        private val savedPropertiesCache = LinkedHashMap<String, CacheEntry<List<PublicPropertyListing>>>(16, 0.75f, true)
        private val myPropertiesCache = LinkedHashMap<String, CacheEntry<List<MyPropertyRow>>>(16, 0.75f, true)
        private val adminPendingCache = LinkedHashMap<String, CacheEntry<List<PropertyAdminListing>>>(8, 0.75f, true)
        private val adminImageCache = LinkedHashMap<String, CacheEntry<List<Pair<PublicPropertyImage, String>>>>(64, 0.75f, true)
        private val adminReportsCache = LinkedHashMap<String, CacheEntry<List<PropertyAdminReport>>>(8, 0.75f, true)
        private val notificationCache = LinkedHashMap<String, CacheEntry<List<PropertyNotification>>>(16, 0.75f, true)

        private data class PublicListingPageCacheKey(
            val offset: Int,
            val pageSize: Int,
            val search: String,
            val listingType: String,
            val listingKind: String,
            val category: String,
            val state: String,
            val city: String,
            val propertyType: String,
            val minPrice: Double?,
            val maxPrice: Double?,
            val minBedrooms: Int?,
            val sortOrder: String
        )

        private data class CachedPublicListingPage(
            val listings: List<PublicPropertyListing>,
            val cachedAt: Long
        )

        private val publicListingPageCache =
            LinkedHashMap<PublicListingPageCacheKey, CachedPublicListingPage>(16, 0.75f, true)

        private var publicListingCacheGeneration = 0L

        private fun invalidatePublicListingCache() {
            synchronized(publicListingPageCache) {
                publicListingCacheGeneration++
                publicListingPageCache.clear()
            }
        }
    }

    /** Returns fresh cached data immediately; if refresh fails, retains the last successful value. */
    private suspend fun <K, V> cached(
        cache: MutableMap<K, CacheEntry<V>>,
        key: K,
        ttlMs: Long,
        fetch: suspend () -> V
    ): V {
        val now = System.currentTimeMillis()
        val existing = synchronized(cache) { cache[key] }
        if (existing != null && now - existing.cachedAt < ttlMs) return existing.value

        return try {
            val fresh = fetch()
            synchronized(cache) {
                cache[key] = CacheEntry(fresh, System.currentTimeMillis())
                while (cache.size > 128) {
                    val iterator = cache.entries.iterator()
                    if (iterator.hasNext()) { iterator.next(); iterator.remove() } else break
                }
            }
            fresh
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (existing != null) existing.value else throw error
        }
    }

    private fun invalidateUserCaches(userId: String) {
        synchronized(savedPropertiesCache) { savedPropertiesCache.remove(userId) }
        synchronized(myPropertiesCache) { myPropertiesCache.remove(userId) }
        synchronized(adminPendingCache) { adminPendingCache.remove(userId) }
        synchronized(adminReportsCache) { adminReportsCache.remove(userId) }
        synchronized(notificationCache) { notificationCache.remove(userId) }
        synchronized(favoriteCache) { favoriteCache.keys.removeAll { it.startsWith("$userId|") } }
    }

    private fun invalidatePropertyCaches(propertyId: String) {
        synchronized(publicDetailCache) { publicDetailCache.remove(propertyId) }
        synchronized(publicImageCache) { publicImageCache.remove(propertyId) }
        synchronized(ownerImageCache) { ownerImageCache.keys.removeAll { it.endsWith("|$propertyId") } }
        synchronized(adminImageCache) { adminImageCache.keys.removeAll { it.endsWith("|$propertyId") } }
        synchronized(ownedPropertyCache) { ownedPropertyCache.keys.removeAll { it.endsWith("|$propertyId") } }
        synchronized(favoriteCache) { favoriteCache.keys.removeAll { it.endsWith("|$propertyId") } }
        synchronized(savedPropertiesCache) { savedPropertiesCache.clear() }
        synchronized(adminPendingCache) { adminPendingCache.clear() }
        invalidatePublicListingCache()
    }

    suspend fun getPublicListings(): List<PublicPropertyListing> =
        client.from("property_public_listings").select().decodeList<PublicPropertyListing>()

    suspend fun getPublicListingsPage(
        offset: Int,
        pageSize: Int = 10,
        search: String = "",
        listingType: String = "all",
        listingKind: String = "property",
        category: String = "all",
        state: String = "",
        city: String = "",
        propertyType: String = "",
        minPrice: Double? = null,
        maxPrice: Double? = null,
        minBedrooms: Int? = null,
        sortOrder: String = "newest"
    ): List<PublicPropertyListing> {

        require(offset >= 0) { "Invalid pagination offset." }
        require(pageSize in 1..50) { "Invalid page size." }

        val cacheKey = PublicListingPageCacheKey(
            offset = offset,
            pageSize = pageSize,
            search = search.trim().lowercase(),
            listingType = listingType,
            listingKind = listingKind,
            category = category,
            state = state.trim().lowercase(),
            city = city.trim().lowercase(),
            propertyType = propertyType.trim().lowercase(),
            minPrice = minPrice,
            maxPrice = maxPrice,
            minBedrooms = minBedrooms,
            sortOrder = sortOrder
        )

        val now = System.currentTimeMillis()
        val cachedPage = synchronized(publicListingPageCache) {
            val cached = publicListingPageCache[cacheKey]
            if (cached != null && now - cached.cachedAt < PUBLIC_LISTING_CACHE_TTL_MS) {
                cached.listings
            } else {
                null
            }
        }

        if (cachedPage != null) return cachedPage
        val stalePage = synchronized(publicListingPageCache) { publicListingPageCache[cacheKey]?.listings }

        val cacheGeneration = synchronized(publicListingPageCache) {
            publicListingCacheGeneration
        }

        val fetchedPage = try {
            client.from("property_public_listings").select {
            filter {
                if (listingKind != "all") {
                    eq("listing_kind", listingKind)
                }

                if (listingType != "all") {
                    eq("listing_type", listingType)
                }

                if (category != "all") {
                    eq("property_category", category)
                }

                if (state.isNotBlank()) {
                    ilike("state", "%${state.trim()}%")
                }

                if (city.isNotBlank()) {
                    ilike("city", "%${city.trim()}%")
                }

                if (propertyType.isNotBlank()) {
                    ilike("property_type", "%${propertyType.trim()}%")
                }

                if (minPrice != null) {
                    gte("price", minPrice)
                }

                if (maxPrice != null) {
                    lte("price", maxPrice)
                }

                if (minBedrooms != null) {
                    gte("bedrooms", minBedrooms)
                }

                if (search.isNotBlank()) {
                    val pattern = "%${search.trim()}%"
                    or {
                        ilike("title", pattern)
                        ilike("property_type", pattern)
                        ilike("city", pattern)
                        ilike("state", pattern)
                        ilike("locality", pattern)
                        ilike("description", pattern)
                    }
                }
            }

            when (sortOrder) {
                "price_low" -> {
                    order("price", Order.ASCENDING)
                    order("id", Order.ASCENDING)
                }

                "price_high" -> {
                    order("price", Order.DESCENDING)
                    order("id", Order.DESCENDING)
                }

                else -> {
                    order("created_at", Order.DESCENDING)
                    order("id", Order.DESCENDING)
                }
            }

            range(
                offset.toLong(),
                (offset + pageSize - 1).toLong()
            )
            }.decodeList<PublicPropertyListing>()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            stalePage?.let { return it } ?: throw error
        }

        synchronized(publicListingPageCache) {
            if (publicListingCacheGeneration == cacheGeneration) {
                publicListingPageCache[cacheKey] =
                    CachedPublicListingPage(fetchedPage, System.currentTimeMillis())

                while (publicListingPageCache.size > PUBLIC_LISTING_CACHE_MAX_PAGES) {
                    val iterator = publicListingPageCache.entries.iterator()
                    if (iterator.hasNext()) {
                        iterator.next()
                        iterator.remove()
                    } else {
                        break
                    }
                }
            }
        }

        return fetchedPage
    }

    suspend fun getPublicListing(propertyId: String): PublicPropertyListing? = cached(
        publicDetailCache, propertyId, PUBLIC_LISTING_CACHE_TTL_MS
    ) {
        client.from("property_public_listings").select {
            filter { eq("id", propertyId) }
        }.decodeList<PublicPropertyListing>().firstOrNull()
    }

    suspend fun getPublicImages(propertyId: String): List<Pair<PublicPropertyImage, String>> = cached(
        publicImageCache, propertyId, SIGNED_IMAGE_CACHE_TTL_MS
    ) {
        val images = client.from("property_public_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
        images.map { image ->
            image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
        }
    }

    suspend fun getOwnerPropertyImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        val userId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to view your property photos.")
        return cached(ownerImageCache, "$userId|$propertyId", SIGNED_IMAGE_CACHE_TTL_MS) {
            val images = client.from("property_images").select {
                filter { eq("property_id", propertyId) }
            }.decodeList<PublicPropertyImage>().sortedWith(
                compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
            )
            images.map { image ->
                image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
            }
        }
    }

    /** Creates a private draft, uploads its photos, records metadata, then submits for review. */
    suspend fun createAndSubmit(
        context: Context,
        publisherType: String,
        agencyName: String?,
        listingType: String,
        category: String,
        propertyType: String,
        title: String,
        description: String,
        price: Double,
        securityDeposit: Double?,
        maintenance: Double?,
        area: Double?,
        areaUnit: String,
        bedrooms: Int?,
        bathrooms: Int?,
        furnishing: String?,
        state: String,
        city: String,
        locality: String?,
        photos: List<Uri>,
        listingKind: String = "property"
    ): String {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in to add a property.")
        require(photos.isNotEmpty()) { "Select at least one property photo." }
        require(photos.size <= 10) { "You can upload up to 10 photos." }
        require(title.trim().length in 5..120) { "Title must be between 5 and 120 characters." }
        require(description.trim().length in 20..5000) { "Description must be between 20 and 5000 characters." }
        require(price > 0.0) { "Enter a valid price." }
        require(bedrooms == null || bedrooms in 0..50) {
            "Bedrooms must be between 0 and 50."
        }
        require(bathrooms == null || bathrooms in 0..50) {
            "Bathrooms must be between 0 and 50."
        }

        val propertyId = UUID.randomUUID().toString()
        val payload = buildJsonObject {
            put("id", propertyId)
            put("publisher_user_id", userId)
            put("publisher_type", publisherType)
            put("agency_name", agencyName?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
            put("listing_kind", listingKind)
            put("listing_type", listingType)
            put("property_category", category)
            put("property_type", propertyType)
            put("title", title.trim())
            put("description", description.trim())
            put("price", price)
            put("currency_code", "INR")
            put("security_deposit", securityDeposit?.let { JsonPrimitive(it) } ?: JsonNull)
            put("maintenance_charges", maintenance?.let { JsonPrimitive(it) } ?: JsonNull)
            put("area", area?.let { JsonPrimitive(it) } ?: JsonNull)
            put("area_unit", areaUnit)
            put("bedrooms", bedrooms?.let { JsonPrimitive(it) } ?: JsonNull)
            put("bathrooms", bathrooms?.let { JsonPrimitive(it) } ?: JsonNull)
            put("furnishing", furnishing?.let { JsonPrimitive(it) } ?: JsonNull)
            put("country", "India")
            put("state", state.trim())
            put("city", city.trim())
            put("locality", locality?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
            put("status", "draft")
        }
        client.from("properties").insert(payload)

        photos.forEachIndexed { index, uri ->
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val extension = when (mime.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                else -> error("Only JPG, PNG and WebP photos are supported.")
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected photo.")
            require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) {
                "Each photo must be between 1 byte and 10 MB. Please choose a smaller photo."
            }
            val imageId = UUID.randomUUID().toString()
            val storagePath = "$propertyId/$imageId.$extension"
            client.storage.from("property-images").upload(storagePath, bytes) {
                upsert = false
                contentType = ContentType.parse(mime)
            }
            val imageMetadata = buildJsonObject {
                put("property_id", propertyId)
                put("storage_path", storagePath)
                put("display_order", index)
                put("is_cover", index == 0)
            }
            client.from("property_images").insert(imageMetadata)
        }

        client.postgrest.rpc(
            "property_submit_for_review",
            buildJsonObject { put("p_property_id", propertyId) }
        )
        invalidatePropertyCaches(propertyId)
        invalidateUserCaches(userId)
        return propertyId
    }



    suspend fun getOwnedProperty(propertyId: String): PropertyAdminListing {
        val userId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to edit your property.")
        return cached(ownedPropertyCache, "$userId|$propertyId", ACCOUNT_CACHE_TTL_MS) {
            client.postgrest.rpc("property_my_listings")
                .decodeList<PropertyAdminListing>()
                .firstOrNull { it.id == propertyId }
                ?: error("Property not found or you do not have permission to edit it.")
        }
    }

    private suspend fun getOwnedImageMetadata(propertyId: String): List<PublicPropertyImage> {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        return client.from("property_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
    }

    suspend fun getOwnedImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        return cached(ownerImageCache, "$userId|$propertyId", SIGNED_IMAGE_CACHE_TTL_MS) {
            getOwnedImageMetadata(propertyId).map { image ->
                image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
            }
        }
    }

    suspend fun updateOwnedProperty(
        propertyId: String,
        publisherType: String,
        listingType: String,
        propertyCategory: String,
        propertyType: String,
        agencyName: String?,
        title: String,
        description: String,
        price: Double,
        securityDeposit: Double?,
        maintenance: Double?,
        area: Double?,
        areaUnit: String?,
        bedrooms: Int?,
        bathrooms: Int?,
        furnishing: String?,
        state: String,
        city: String,
        locality: String?,
        listingKind: String = "property"
    ) {
        require(title.trim().length in 5..120) { "Title must be between 5 and 120 characters." }
        require(description.trim().length in 20..5000) { "Description must be between 20 and 5000 characters." }
        require(price > 0) { "Price must be greater than zero." }
        require(bedrooms == null || bedrooms in 0..50) {
            "Bedrooms must be between 0 and 50."
        }
        require(bathrooms == null || bathrooms in 0..50) {
            "Bathrooms must be between 0 and 50."
        }
        client.from("properties").update(buildJsonObject {
            put("publisher_type", publisherType)
            put("listing_kind", listingKind)
            put("listing_type", listingType)
            put("property_category", propertyCategory)
            put("property_type", propertyType)
            put("agency_name", agencyName?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
            put("title", title.trim())
            put("description", description.trim())
            put("price", price)
            put("security_deposit", securityDeposit?.let { JsonPrimitive(it) } ?: JsonNull)
            put("maintenance_charges", maintenance?.let { JsonPrimitive(it) } ?: JsonNull)
            put("area", area?.let { JsonPrimitive(it) } ?: JsonNull)
            put("area_unit", areaUnit?.let { JsonPrimitive(it) } ?: JsonNull)
            put("bedrooms", bedrooms?.let { JsonPrimitive(it) } ?: JsonNull)
            put("bathrooms", bathrooms?.let { JsonPrimitive(it) } ?: JsonNull)
            put("furnishing", furnishing?.let { JsonPrimitive(it) } ?: JsonNull)
            put("state", state.trim())
            put("city", city.trim())
            put("locality", locality?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
        }) {
            filter { eq("id", propertyId) }
        }
        invalidatePropertyCaches(propertyId)
        val ownerId = client.auth.currentUserOrNull()?.id
        if (ownerId != null) invalidateUserCaches(ownerId)
        val saved = getOwnedProperty(propertyId)
        check(
            saved.listingKind == listingKind &&
            saved.publisherType == publisherType &&
                saved.listingType == listingType &&
                saved.propertyCategory == propertyCategory &&
                saved.propertyType == propertyType &&
            saved.title == title.trim() &&
                saved.description == description.trim() &&
                saved.price == price &&
                saved.city == city.trim() &&
                saved.state == state.trim()
        ) {
            "The property update was not confirmed by the server. Check listing status and permissions, then retry."
        }
    }

    suspend fun addOwnedImages(context: Context, propertyId: String, photos: List<Uri>) {
        require(photos.isNotEmpty()) { "Choose at least one photo." }
        val current = getOwnedImageMetadata(propertyId)
        require(current.size + photos.size <= 10) { "A property can have up to 10 photos." }
        var nextOrder = (current.maxOfOrNull { it.displayOrder } ?: -1) + 1
        photos.forEach { uri ->
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val extension = when (mime.lowercase()) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg", "image/jpg" -> "jpg"
                else -> error("Only JPG, PNG and WebP photos are supported.")
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected photo.")
            require(bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) {
                "Each photo must be 10 MB or smaller."
            }
            val imageId = UUID.randomUUID().toString()
            val storagePath = "$propertyId/$imageId.$extension"
            client.storage.from("property-images").upload(storagePath, bytes) {
                upsert = false
                contentType = ContentType.parse(mime)
            }
            try {
                client.from("property_images").insert(buildJsonObject {
                    put("property_id", propertyId)
                    put("storage_path", storagePath)
                    put("display_order", nextOrder)
                    put("is_cover", current.isEmpty() && nextOrder == 0)
                })
            } catch (error: Throwable) {
                runCatching { client.storage.from("property-images").delete(listOf(storagePath)) }
                throw error
            }
            nextOrder++
        }
        invalidatePropertyCaches(propertyId)
    }

    suspend fun removeOwnedImage(propertyId: String, image: PublicPropertyImage) {
        val images = getOwnedImageMetadata(propertyId)
        require(images.size > 1) { "A property must keep at least one photo." }
        require(images.any { it.id == image.id && it.storagePath == image.storagePath }) {
            "Selected photo does not belong to this property. Reload and try again."
        }
        if (image.isCover) {
            val replacement = images.first { it.id != image.id }
            client.from("property_images").update(buildJsonObject { put("is_cover", false) }) {
                filter { eq("id", image.id ?: error("Image ID missing")) }
            }
            client.from("property_images").update(buildJsonObject { put("is_cover", true) }) {
                filter { eq("id", replacement.id ?: error("Image ID missing")) }
            }
        }
        client.storage.from("property-images").delete(listOf(image.storagePath))
        client.from("property_images").delete {
            filter { eq("id", image.id ?: error("Image ID missing")) }
        }
        invalidatePropertyCaches(propertyId)
    }

    suspend fun setOwnedImageCover(imageId: String, propertyId: String) {
        val images = getOwnedImageMetadata(propertyId)
        require(images.any { it.id == imageId }) { "Selected photo does not belong to this property." }
        client.from("property_images").update(buildJsonObject { put("is_cover", false) }) {
            filter { eq("property_id", propertyId) }
        }
        client.from("property_images").update(buildJsonObject { put("is_cover", true) }) {
            filter { eq("id", imageId); eq("property_id", propertyId) }
        }
        val updated = getOwnedImageMetadata(propertyId)
        check(updated.count { it.isCover } == 1 && updated.any { it.id == imageId && it.isCover }) {
            "Cover photo change could not be verified. Please reload and try again."
        }
        invalidatePropertyCaches(propertyId)
    }

    suspend fun moveOwnedImage(imageId: String, propertyId: String, direction: Int) {
        require(direction == -1 || direction == 1)
        val images = getOwnedImageMetadata(propertyId).sortedBy { it.displayOrder }
        val index = images.indexOfFirst { it.id == imageId }
        val target = index + direction
        require(index >= 0) { "Selected photo was not found. Reload the property and try again." }
        if (target !in images.indices) return
        val reordered = images.toMutableList().apply {
            val item = removeAt(index)
            add(target, item)
        }
        reordered.forEachIndexed { order, image ->
            client.from("property_images").update(buildJsonObject { put("display_order", order) }) {
                filter { eq("id", image.id ?: error("Image ID missing")) }
            }
        }
        invalidatePropertyCaches(propertyId)
    }

    suspend fun isFavorite(propertyId: String): Boolean {
        val userId = client.auth.currentUserOrNull()?.id ?: return false
        return cached(favoriteCache, "$userId|$propertyId", ACCOUNT_CACHE_TTL_MS) {
            client.from("property_favorites").select {
                filter { eq("user_id", userId); eq("property_id", propertyId) }
            }.decodeList<PropertyFavoriteRow>().isNotEmpty()
        }
    }

    suspend fun setFavorite(propertyId: String, saved: Boolean) {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in to save properties.")
        if (saved) {
            client.from("property_favorites").insert(buildJsonObject {
                put("user_id", userId)
                put("property_id", propertyId)
            })
        } else {
            client.from("property_favorites").delete {
                filter { eq("user_id", userId); eq("property_id", propertyId) }
            }
        }
        synchronized(favoriteCache) { favoriteCache.remove("$userId|$propertyId") }
        invalidateUserCaches(userId)
    }

    suspend fun getSavedProperties(): List<PublicPropertyListing> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in to view saved properties.")
        return cached(savedPropertiesCache, userId, ACCOUNT_CACHE_TTL_MS) {
            val ids = client.from("property_favorites").select {
                filter { eq("user_id", userId) }
            }.decodeList<PropertyFavoriteRow>().map { it.propertyId }
            if (ids.isEmpty()) emptyList() else {
                val listings = getPublicListings().associateBy { it.id }
                ids.mapNotNull { listings[it] }
            }
        }
    }

    suspend fun getMyProperties(): List<MyPropertyRow> {
        val userId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to view your properties.")
        return cached(myPropertiesCache, userId, ACCOUNT_CACHE_TTL_MS) {
            client.postgrest.rpc("property_my_listings").decodeList<MyPropertyRow>()
                .sortedByDescending { it.createdAt.orEmpty() }
        }
    }

    /** Owner-controlled lifecycle transitions; database trigger enforces allowed statuses. */
    suspend fun updateOwnerStatus(propertyId: String, status: String) {
        require(status in setOf("paused", "rented", "sold")) { "Unsupported listing status." }
        client.from("properties").update(buildJsonObject { put("status", status) }) {
            filter { eq("id", propertyId) }
        }
        invalidatePropertyCaches(propertyId)
        client.auth.currentUserOrNull()?.id?.let(::invalidateUserCaches)
    }

    suspend fun deleteOwnedProperty(propertyId: String) {
        client.from("properties").delete {
            filter { eq("id", propertyId) }
        }
        invalidatePropertyCaches(propertyId)
        client.auth.currentUserOrNull()?.id?.let(::invalidateUserCaches)
    }

    suspend fun resubmitProperty(propertyId: String) {
        client.postgrest.rpc(
            "property_submit_for_review",
            buildJsonObject { put("p_property_id", propertyId) }
        )
        invalidatePropertyCaches(propertyId)
        client.auth.currentUserOrNull()?.id?.let(::invalidateUserCaches)
    }

    suspend fun openPropertyChat(propertyId: String): String {
        client.auth.currentUserOrNull() ?: error("Please sign in to contact the publisher.")
        return client.postgrest.rpc(
            "property_open_chat",
            buildJsonObject { put("p_property_id", propertyId) }
        ).decodeAs<String>()
    }


    suspend fun isPropertyAdmin(): Boolean =
        client.postgrest.rpc("is_property_admin").decodeAs<Boolean>()

    suspend fun getAdminOnlineStats(): PropertyAdminOnlineStats {
        val rows = client.postgrest
            .rpc("admin_online_user_stats")
            .decodeList<PropertyAdminOnlineStats>()

        return rows.singleOrNull()
            ?: error("Admin statistics are unavailable.")
    }

    suspend fun getAdminPendingListings(): List<PropertyAdminListing> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        return cached(adminPendingCache, userId, ADMIN_CACHE_TTL_MS) {
            client.postgrest.rpc(
                "property_admin_listings",
                buildJsonObject { put("p_status", "pending_approval") }
            ).decodeList<PropertyAdminListing>().sortedBy { it.createdAt.orEmpty() }
        }
    }

    suspend fun getAdminReportListing(propertyId: String): PropertyAdminListing? {
        client.auth.currentUserOrNull()?.id
            ?: error("Please sign in.")
        return client.postgrest.rpc("property_admin_listings")
            .decodeList<PropertyAdminListing>().firstOrNull { it.id == propertyId }
    }

    suspend fun getAdminPropertyImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        return cached(adminImageCache, "$userId|$propertyId", SIGNED_IMAGE_CACHE_TTL_MS) {
            val images = client.from("property_images").select {
                filter { eq("property_id", propertyId) }
            }.decodeList<PublicPropertyImage>().sortedWith(
                compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
            )
            images.map { image ->
                image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
            }
        }
    }

    suspend fun reviewProperty(propertyId: String, approve: Boolean, rejectionReason: String? = null) {
        client.postgrest.rpc(
            "property_admin_review",
            buildJsonObject {
                put("p_property_id", propertyId)
                put("p_decision", if (approve) "approve" else "reject")
                put("p_rejection_reason", rejectionReason?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        )
        invalidatePropertyCaches(propertyId)
        client.auth.currentUserOrNull()?.id?.let(::invalidateUserCaches)
    }

    suspend fun getAdminReports(): List<PropertyAdminReport> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        return cached(adminReportsCache, userId, ADMIN_CACHE_TTL_MS) {
            client.from("property_reports").select().decodeList<PropertyAdminReport>()
                .filter {
                    it.status == "open" ||
                    it.status == "reviewing" ||
                    it.status == "on_hold"
                }
                .sortedBy { it.createdAt.orEmpty() }
        }
    }

    suspend fun holdAdminReport(reportId: String, hold: Boolean) {
        val reviewerId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in.")

        val updated = client.postgrest.rpc(
            "property_admin_set_report_hold",
            buildJsonObject {
                put("p_report_id", reportId)
                put("p_action", if (hold) "hold" else "resume")
            }
        ).decodeAs<PropertyAdminReport>()

        invalidatePropertyCaches(updated.propertyId)
        invalidateUserCaches(reviewerId)
    }

    suspend fun updateAdminReport(reportId: String, status: String) {
        require(status in setOf("reviewing", "resolved", "dismissed"))
        val reviewerId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        client.from("property_reports").update(buildJsonObject {
            put("status", status)
            put("reviewed_by", reviewerId)
            put("reviewed_at", java.time.Instant.now().toString())
        }) { filter { eq("id", reportId) } }
        invalidateUserCaches(reviewerId)
    }

    suspend fun submitPropertyReport(
        propertyId: String,
        reason: String,
        details: String?
    ) {
        val reporterId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to report a property.")

        require(reason in setOf(
            "fake_listing",
            "wrong_photos",
            "incorrect_details",
            "spam",
            "duplicate",
            "other"
        )) { "Please select a valid report reason." }

        try {
            client.from("property_reports").insert(buildJsonObject {
                put("property_id", propertyId)
                put("reporter_user_id", reporterId)
                put("reason", reason)
                put("details", details?.trim()?.takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull)
            })
        } catch (e: Exception) {
            val errorText = e.message.orEmpty()
            if ("23505" in errorText || "duplicate key" in errorText.lowercase()) {
                throw IllegalStateException("You have already reported this property.")
            }
            throw e
        }
        synchronized(adminReportsCache) { adminReportsCache.clear() }
    }


    suspend fun getPropertyNotifications(): List<PropertyNotification> {
        val userId = client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to view notifications.")
        return cached(notificationCache, userId, NOTIFICATION_CACHE_TTL_MS) {
            client.from("property_notifications").select()
                .decodeList<PropertyNotification>()
                .sortedByDescending { it.createdAt }
        }
    }

    suspend fun markPropertyNotificationRead(notificationId: String) {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        client.from("property_notifications").update(
            buildJsonObject { put("read_at", java.time.Instant.now().toString()) }
        ) {
            filter { eq("id", notificationId) }
        }
        client.auth.currentUserOrNull()?.id?.let { userId ->
            synchronized(notificationCache) { notificationCache.remove(userId) }
        }
    }

    suspend fun deletePropertyNotification(notificationId: String) {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        client.from("property_notifications").delete {
            filter { eq("id", notificationId) }
        }
        client.auth.currentUserOrNull()?.id?.let { userId ->
            synchronized(notificationCache) { notificationCache.remove(userId) }
        }
    }
}
