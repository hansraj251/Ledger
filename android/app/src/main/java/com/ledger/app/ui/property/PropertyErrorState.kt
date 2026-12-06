package com.ledger.app.ui.property

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal const val PROPERTY_OFFLINE_MESSAGE =
    "Internet connection unavailable. Please check your connection and retry."

internal fun Throwable.toPropertyErrorMessage(fallback: String): String {
    val chain = generateSequence(this) { it.cause }.toList()

    val isNetworkError = chain.any { error ->
        error is java.io.IOException ||
            error is java.net.UnknownHostException ||
            error is java.net.ConnectException ||
            error is java.net.NoRouteToHostException ||
            error is java.net.SocketException ||
            error is java.net.SocketTimeoutException
    } || chain.mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()
        .let { message ->
            listOf(
                "unable to resolve host",
                "no address associated with hostname",
                "network is unreachable",
                "failed to connect",
                "connection refused",
                "connection reset",
                "connection timed out",
                "timeout"
            ).any { message.contains(it) }
        }

    return if (isNetworkError) PROPERTY_OFFLINE_MESSAGE
    else message ?: fallback
}

@Composable
internal fun PropertyErrorState(
    message: String,
    onRetry: () -> Unit
) {
    val offline = message == PROPERTY_OFFLINE_MESSAGE

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (offline) "You're offline" else "Couldn't load this page",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = if (offline) {
                "Check your internet connection and try again."
            } else {
                message
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = onRetry,
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Retry")
        }
    }
}
