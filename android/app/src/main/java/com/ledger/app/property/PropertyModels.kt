package com.ledger.app.property

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PublicPropertyListing(
    val id: String,
    @SerialName("publisher_type") val publisherType: String,
    @SerialName("agency_name") val agencyName: String? = null,
    @SerialName("listing_type") val listingType: String,
    @SerialName("property_category") val propertyCategory: String,
    @SerialName("property_type") val propertyType: String,
    val title: String,
    val description: String,
    val price: Double,
    @SerialName("currency_code") val currencyCode: String = "INR",
    @SerialName("security_deposit") val securityDeposit: Double? = null,
    @SerialName("maintenance_charges") val maintenanceCharges: Double? = null,
    @SerialName("is_price_negotiable") val isPriceNegotiable: Boolean = false,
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
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("listing_kind") val listingKind: String = "property"
)

@Serializable
data class PropertyNotification(
    val id: String,
    val type: String,
    val title: String,
    val body: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("read_at") val readAt: String? = null
)
