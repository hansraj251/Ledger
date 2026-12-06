package com.ledger.app.marketplace

import com.ledger.app.cloudgroup.CloudSupabaseClient
import com.ledger.app.property.PublicPropertyListing
import com.ledger.app.service.ServiceListing
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.functions.functions
import io.ktor.client.call.body
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
data class MarketplaceFeedRow(
    @SerialName("listing_kind") val listingKind: String,
    @SerialName("listing_id") val listingId: String,
    @SerialName("is_premium") val isPremium: Boolean,
    @SerialName("created_at") val createdAt: String,
    val payload: JsonObject,
)

sealed interface MarketplaceFeedEntry {
    val id: String
    val isPremium: Boolean

    data class Property(
        val listing: PublicPropertyListing,
        override val isPremium: Boolean,
    ) : MarketplaceFeedEntry {
        override val id: String get() = listing.id
    }

    data class Service(
        val listing: ServiceListing,
        override val isPremium: Boolean,
    ) : MarketplaceFeedEntry {
        override val id: String get() = listing.id
    }
}

@Serializable
data class MarketplacePurchaseVerification(
    val verified: Boolean,
    @SerialName("marketplacePremium") val marketplacePremium: Boolean,
    val status: String,
    @SerialName("expiresAt") val expiresAt: String? = null,
)

/** Server-ranked Marketplace feed. The server returns only the existing public-view payloads. */
class MarketplaceFeedRepository {
    private val client = CloudSupabaseClient.client
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getPage(
        offset: Int,
        pageSize: Int = 10,
        search: String = "",
        state: String = "",
        city: String = "",
        listingKind: String = "all",
        listingType: String = "all",
        category: String = "all",
        propertyType: String = "",
        minPrice: Double? = null,
        maxPrice: Double? = null,
        minBedrooms: Int? = null,
        sortOrder: String = "newest",
        nearbyLatitude: Double? = null,
        nearbyLongitude: Double? = null,
        nearbyRadiusKm: Double = 25.0,
    ): List<MarketplaceFeedEntry> {
        require(offset >= 0) { "Invalid Marketplace offset." }
        require(pageSize in 1..50) { "Invalid Marketplace page size." }

        val rows = client.postgrest.rpc(
            "marketplace_unified_feed",
            buildJsonObject {
                put("p_offset", offset)
                put("p_page_size", pageSize)
                put("p_search", search.trim())
                put("p_state", state.trim())
                put("p_city", city.trim())
                put("p_listing_kind", listingKind)
                put("p_listing_type", listingType)
                put("p_category", category)
                put("p_property_type", propertyType.trim())
                minPrice?.let { put("p_min_price", it) }
                maxPrice?.let { put("p_max_price", it) }
                minBedrooms?.let { put("p_min_bedrooms", it) }
                put("p_sort_order", sortOrder)
                require((nearbyLatitude == null) == (nearbyLongitude == null)) {
                    "Nearby search requires both latitude and longitude."
                }
                if (nearbyLatitude != null && nearbyLongitude != null) {
                    require(nearbyLatitude in -90.0..90.0 && nearbyLongitude in -180.0..180.0) {
                        "Invalid nearby coordinates."
                    }
                    require(nearbyRadiusKm in 1.0..100.0) { "Nearby radius must be between 1 and 100 km." }
                    put("p_nearby_latitude", nearbyLatitude)
                    put("p_nearby_longitude", nearbyLongitude)
                    put("p_nearby_radius_km", nearbyRadiusKm)
                }
            },
        ).decodeList<MarketplaceFeedRow>()

        return rows.mapNotNull { row ->
            when (row.listingKind) {
                "property", "item" -> MarketplaceFeedEntry.Property(
                    listing = json.decodeFromJsonElement<PublicPropertyListing>(row.payload),
                    isPremium = row.isPremium,
                )
                "services" -> MarketplaceFeedEntry.Service(
                    listing = json.decodeFromJsonElement<ServiceListing>(row.payload),
                    isPremium = row.isPremium,
                )
                else -> null
            }
        }
    }

    /** Call for each owned purchase during Billing refresh/restore, not only at purchase time. */
    suspend fun verifyPurchase(
        purchaseToken: String,
        productId: String,
        expectedUserId: String,
    ): MarketplacePurchaseVerification {
        require(purchaseToken.isNotBlank()) { "Missing Google Play purchase token." }
        require(productId == "ledger_premium_yearly") {
            "Unsupported Marketplace Premium product."
        }
        require(expectedUserId.isNotBlank()) { "A signed-in Ledger Online account is required." }
        val response = client.functions.invoke(
            "marketplace-verify-purchase",
            buildJsonObject {
                put("purchaseToken", purchaseToken)
                put("productId", productId)
                put("expectedUserId", expectedUserId)
            },
        )
        return response.body<MarketplacePurchaseVerification>()
    }
}
