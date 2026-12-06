package com.ledger.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build

@SuppressLint("MissingPermission")
fun requestServiceDeviceLocation(context: Context, onResult: (Location?) -> Unit) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val lastKnown = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        .firstNotNullOfOrNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            manager.getCurrentLocation(
                LocationManager.NETWORK_PROVIDER,
                null,
                context.mainExecutor
            ) { current -> onResult(current ?: lastKnown) }
        }.onFailure { onResult(lastKnown) }
    } else {
        onResult(lastKnown)
    }
}
