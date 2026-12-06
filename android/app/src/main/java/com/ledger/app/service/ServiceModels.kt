package com.ledger.app.service

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ServiceCategory(
    val slug: String,
    val name: String,
    val description: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0
)

@Serializable
data class ServiceBusiness(
    val id: String,
    @SerialName("owner_user_id") val ownerUserId: String? = null,
    @SerialName("business_name") val businessName: String,
    @SerialName("business_description") val businessDescription: String,
    @SerialName("business_type") val businessType: String? = null,
    @SerialName("website_url") val websiteUrl: String? = null,
    val country: String = "India",
    val state: String? = null,
    val city: String? = null,
    val locality: String? = null,
    val pincode: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val status: String = "draft",
    @SerialName("rejection_reason") val rejectionReason: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class ServiceListing(
    val id: String,
    @SerialName("business_id") val businessId: String,
    @SerialName("business_name") val businessName: String? = null,
    @SerialName("category_slug") val categorySlug: String,
    @SerialName("category_name") val categoryName: String? = null,
    @SerialName("service_name") val serviceName: String,
    val description: String,
    @SerialName("pricing_type") val pricingType: String,
    val price: Double? = null,
    @SerialName("price_unit") val priceUnit: String? = null,
    @SerialName("currency_code") val currencyCode: String = "INR",
    @SerialName("service_mode") val serviceMode: String,
    val country: String = "India",
    val state: String,
    val city: String,
    val locality: String? = null,
    @SerialName("service_radius_km") val serviceRadiusKm: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("cover_storage_path") val coverStoragePath: String? = null,
    val status: String? = null,
    @SerialName("rejection_reason") val rejectionReason: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null
)

@Serializable
data class ServiceImage(
    val id: String? = null,
    @SerialName("service_id") val serviceId: String,
    @SerialName("storage_path") val storagePath: String,
    @SerialName("display_order") val displayOrder: Int = 0,
    @SerialName("is_cover") val isCover: Boolean = false
)


@Serializable
data class NearbyServiceListing(
    @SerialName("service_id") val serviceId: String,
    @SerialName("business_id") val businessId: String,
    @SerialName("business_name") val businessName: String,
    @SerialName("category_slug") val categorySlug: String,
    @SerialName("category_name") val categoryName: String,
    @SerialName("service_name") val serviceName: String,
    val description: String,
    @SerialName("pricing_type") val pricingType: String,
    val price: Double? = null,
    @SerialName("price_unit") val priceUnit: String? = null,
    @SerialName("currency_code") val currencyCode: String = "INR",
    @SerialName("service_mode") val serviceMode: String,
    val country: String,
    val state: String,
    val city: String,
    val locality: String? = null,
    @SerialName("service_radius_km") val serviceRadiusKm: Double? = null,
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("cover_storage_path") val coverStoragePath: String? = null
) {
    fun toServiceListing() = ServiceListing(
        id = serviceId, businessId = businessId, businessName = businessName,
        categorySlug = categorySlug, categoryName = categoryName, serviceName = serviceName,
        description = description, pricingType = pricingType, price = price, priceUnit = priceUnit,
        currencyCode = currencyCode, serviceMode = serviceMode, country = country, state = state,
        city = city, locality = locality, serviceRadiusKm = serviceRadiusKm,
        createdAt = createdAt, distanceKm = distanceKm, coverStoragePath = coverStoragePath
    )
}
