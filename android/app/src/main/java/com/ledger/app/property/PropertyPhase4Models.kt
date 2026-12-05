package com.ledger.app.property

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PropertyFavoriteRow(@SerialName("property_id") val propertyId: String)

@Serializable
data class MyPropertyRow(
    val id: String,
    val title: String,
    @SerialName("listing_type") val listingType: String,
    @SerialName("listing_kind") val listingKind: String = "property",
    @SerialName("property_type") val propertyType: String = "",
    val price: Double,
    val status: String,
    val city: String,
    val state: String,
    val locality: String? = null,
    @SerialName("rejection_reason") val rejectionReason: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null
)
