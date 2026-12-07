package com.ledger.app.property

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PropertyAdminListing(
    val id: String,
    @SerialName("publisher_user_id") val publisherUserId: String,
    @SerialName("publisher_type") val publisherType: String,
    @SerialName("agency_name") val agencyName: String? = null,
    @SerialName("listing_kind") val listingKind: String = "property",
    @SerialName("listing_type") val listingType: String,
    @SerialName("property_category") val propertyCategory: String,
    @SerialName("property_type") val propertyType: String,
    val title: String,
    val description: String,
    val price: Double,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("security_deposit") val securityDeposit: Double? = null,
    @SerialName("maintenance_charges") val maintenanceCharges: Double? = null,
    @SerialName("is_price_negotiable") val isPriceNegotiable: Boolean,
    val area: Double? = null,
    @SerialName("area_unit") val areaUnit: String? = null,
    val bedrooms: Int? = null,
    val bathrooms: Int? = null,
    val furnishing: String? = null,
    @SerialName("parking_available") val parkingAvailable: Boolean? = null,
    @SerialName("floor_number") val floorNumber: String? = null,
    @SerialName("property_age_years") val propertyAgeYears: Int? = null,
    @SerialName("available_from") val availableFrom: String? = null,
    val country: String,
    val state: String,
    val city: String,
    val locality: String? = null,
    val pincode: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val status: String,
    @SerialName("rejection_reason") val rejectionReason: String? = null,
    @SerialName("reviewed_by") val reviewedBy: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String
)

@Serializable
data class PropertyAdminReport(
    val id: String,
    @SerialName("property_id") val propertyId: String,
    val reason: String,
    val details: String? = null,
    val status: String,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("reporter_user_id") val reporterUserId: String? = null,
    @SerialName("reviewed_by") val reviewedBy: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null
)

@Serializable
data class PropertyAdminOnlineStats(
    @SerialName("total_users") val totalUsers: Long,
    @SerialName("total_premium_users") val totalPremiumUsers: Long
)
