package com.ledger.app.read

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal fun readConnectionMessage(error: Throwable, accountConnected: Boolean): String {
    if (!accountConnected) {
        return "Connect your Ledger Online account to access the reading library. Once connected, tap Retry."
    }

    var current: Throwable? = error
    repeat(8) {
        val item = current ?: return@repeat
        if (item is UnknownHostException ||
            item is SocketException ||
            item is SocketTimeoutException ||
            item is IOException ||
            item.message.orEmpty().contains("unable to resolve host", ignoreCase = true) ||
            item.message.orEmpty().contains("no address associated with hostname", ignoreCase = true) ||
            item.message.orEmpty().contains("network is unreachable", ignoreCase = true) ||
            item.message.orEmpty().contains("failed to connect", ignoreCase = true)
        ) {
            return "You appear to be offline. Check your internet connection and try again."
        }
        current = item.cause
    }
    return "We couldn't complete this request right now. Please try again."
}

@Composable
internal fun ReadConnectionNotice(
    message: String,
    onRetry: () -> Unit,
    retryLabel: String = "Retry"
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF4FB)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                if (message.contains("Ledger Online", ignoreCase = true)) "Account connection needed"
                else if (message.contains("offline", ignoreCase = true)) "You're offline"
                else "Couldn't load this right now",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF243B5A)
            )
            Text(message, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF53647A))
            Button(onClick = onRetry) { Text(retryLabel) }
        }
    }
}
