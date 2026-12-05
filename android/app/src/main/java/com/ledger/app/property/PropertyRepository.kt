package com.ledger.app.property

import android.content.Context
import android.net.Uri
import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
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

    suspend fun getPublicListings(): List<PublicPropertyListing> =
        client.from("property_public_listings").select().decodeList<PublicPropertyListing>()

    suspend fun getPublicListing(propertyId: String): PublicPropertyListing? =
        client.from("property_public_listings").select {
            filter { eq("id", propertyId) }
        }.decodeList<PublicPropertyListing>().firstOrNull()

    suspend fun getPublicImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        val images = client.from("property_public_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { image ->
            image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
        }
    }

    suspend fun getOwnerPropertyImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        client.auth.currentUserOrNull() ?: error("Please sign in to view your property photos.")
        val images = client.from("property_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { image ->
            image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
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
        photos: List<Uri>
    ): String {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in to add a property.")
        require(photos.isNotEmpty()) { "Select at least one property photo." }
        require(photos.size <= 10) { "You can upload up to 10 photos." }
        require(title.trim().length in 5..120) { "Title must be between 5 and 120 characters." }
        require(description.trim().length in 20..5000) { "Description must be between 20 and 5000 characters." }
        require(price > 0.0) { "Enter a valid price." }

        val propertyId = UUID.randomUUID().toString()
        val payload = buildJsonObject {
            put("id", propertyId)
            put("publisher_user_id", userId)
            put("publisher_type", publisherType)
            put("agency_name", agencyName?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull)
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
        return propertyId
    }



    suspend fun getOwnedProperty(propertyId: String): PropertyAdminListing {
        client.auth.currentUserOrNull() ?: error("Please sign in to edit your property.")
        return client.from("property_my_listings").select {
            filter { eq("id", propertyId) }
        }.decodeList<PropertyAdminListing>().firstOrNull()
            ?: error("Property not found or you do not have permission to edit it.")
    }

    private suspend fun getOwnedImageMetadata(propertyId: String): List<PublicPropertyImage> {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        return client.from("property_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
    }

    suspend fun getOwnedImages(propertyId: String): List<Pair<PublicPropertyImage, String>> =
        getOwnedImageMetadata(propertyId).map { image ->
            image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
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
        locality: String?
    ) {
        require(title.trim().length in 5..120) { "Title must be between 5 and 120 characters." }
        require(description.trim().length in 20..5000) { "Description must be between 20 and 5000 characters." }
        require(price > 0) { "Price must be greater than zero." }
        client.from("properties").update(buildJsonObject {
            put("publisher_type", publisherType)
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
        val saved = getOwnedProperty(propertyId)
        check(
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
    }

    suspend fun isFavorite(propertyId: String): Boolean {
        val userId = client.auth.currentUserOrNull()?.id ?: return false
        return client.from("property_favorites").select {
            filter { eq("user_id", userId); eq("property_id", propertyId) }
        }.decodeList<PropertyFavoriteRow>().isNotEmpty()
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
    }

    suspend fun getSavedProperties(): List<PublicPropertyListing> {
        val userId = client.auth.currentUserOrNull()?.id ?: error("Please sign in to view saved properties.")
        val ids = client.from("property_favorites").select {
            filter { eq("user_id", userId) }
        }.decodeList<PropertyFavoriteRow>().map { it.propertyId }
        if (ids.isEmpty()) return emptyList()
        val listings = getPublicListings().associateBy { it.id }
        return ids.mapNotNull { listings[it] }
    }

    suspend fun getMyProperties(): List<MyPropertyRow> {
        client.auth.currentUserOrNull() ?: error("Please sign in to view your properties.")
        return client.from("property_my_listings").select().decodeList<MyPropertyRow>()
            .sortedByDescending { it.createdAt.orEmpty() }
    }

    /** Owner-controlled lifecycle transitions; database trigger enforces allowed statuses. */
    suspend fun updateOwnerStatus(propertyId: String, status: String) {
        require(status in setOf("paused", "rented", "sold")) { "Unsupported listing status." }
        client.from("properties").update(buildJsonObject { put("status", status) }) {
            filter { eq("id", propertyId) }
        }
    }

    suspend fun deleteOwnedProperty(propertyId: String) {
        client.from("properties").delete {
            filter { eq("id", propertyId) }
        }
    }

    suspend fun resubmitProperty(propertyId: String) {
        client.postgrest.rpc(
            "property_submit_for_review",
            buildJsonObject { put("p_property_id", propertyId) }
        )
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

    suspend fun getAdminPendingListings(): List<PropertyAdminListing> =
        client.from("property_admin_listings").select {
            filter { eq("status", "pending_approval") }
        }.decodeList<PropertyAdminListing>().sortedBy { it.createdAt.orEmpty() }

    suspend fun getAdminPropertyImages(propertyId: String): List<Pair<PublicPropertyImage, String>> {
        val images = client.from("property_images").select {
            filter { eq("property_id", propertyId) }
        }.decodeList<PublicPropertyImage>().sortedWith(
            compareByDescending<PublicPropertyImage> { it.isCover }.thenBy { it.displayOrder }
        )
        return images.map { image ->
            image to client.storage.from("property-images").createSignedUrl(image.storagePath, 60.minutes)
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
    }

    suspend fun getAdminReports(): List<PropertyAdminReport> =
        client.from("property_reports").select().decodeList<PropertyAdminReport>()
            .filter { it.status == "open" || it.status == "reviewing" }
            .sortedBy { it.createdAt.orEmpty() }

    suspend fun updateAdminReport(reportId: String, status: String) {
        require(status in setOf("reviewing", "resolved", "dismissed"))
        val reviewerId = client.auth.currentUserOrNull()?.id ?: error("Please sign in.")
        client.from("property_reports").update(buildJsonObject {
            put("status", status)
            put("reviewed_by", reviewerId)
            put("reviewed_at", java.time.Instant.now().toString())
        }) { filter { eq("id", reportId) } }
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
    }


    suspend fun getPropertyNotifications(): List<PropertyNotification> {
        client.auth.currentUserOrNull() ?: error("Please sign in to view notifications.")
        return client.from("property_notifications").select()
            .decodeList<PropertyNotification>()
            .sortedByDescending { it.createdAt }
    }

    suspend fun markPropertyNotificationRead(notificationId: String) {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        client.from("property_notifications").update(
            buildJsonObject { put("read_at", java.time.Instant.now().toString()) }
        ) {
            filter { eq("id", notificationId) }
        }
    }

    suspend fun deletePropertyNotification(notificationId: String) {
        client.auth.currentUserOrNull() ?: error("Please sign in.")
        client.from("property_notifications").delete {
            filter { eq("id", notificationId) }
        }
    }
}
