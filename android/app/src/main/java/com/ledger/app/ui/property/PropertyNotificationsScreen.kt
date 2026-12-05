package com.ledger.app.ui.property

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ledger.app.property.PropertyNotification
import com.ledger.app.property.PropertyRepository
import kotlinx.coroutines.launch

@Composable
fun PropertyNotificationsScreen(
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val scope = rememberCoroutineScope()

    var notifications by remember { mutableStateOf<List<PropertyNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching { repository.getPropertyNotifications() }
                .onSuccess { notifications = it }
                .onFailure { error = it.message ?: "Unable to load notifications." }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    androidx.compose.material3.Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color(0xFFF6F7FB))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Property Notifications",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close"
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            when {
                loading -> CircularProgressIndicator()

                error != null -> Column {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = ::load) { Text("Retry") }
                }

                notifications.isEmpty() -> Text("No property notifications yet.")

                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(notifications, key = { it.id }) { notification ->
                        Surface(
                            color = if (notification.readAt == null) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.White
                            },
                            shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, Color(0xFFE7EAF0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    notification.title,
                                    fontWeight = FontWeight.SemiBold
                                )

                                Spacer(Modifier.height(4.dp))

                                Text(
                                    notification.body,
                                    style = MaterialTheme.typography.bodyMedium
                                )

                                Spacer(Modifier.height(4.dp))

                                Text(
                                    notification.createdAt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    if (notification.readAt == null) {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching {
                                                        repository.markPropertyNotificationRead(notification.id)
                                                    }.onSuccess {
                                                        load()
                                                    }.onFailure {
                                                        error = it.message
                                                            ?: "Unable to mark notification read."
                                                    }
                                                }
                                            }
                                        ) {
                                            Text("Mark as read")
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching {
                                                        repository.deletePropertyNotification(notification.id)
                                                    }.onSuccess {
                                                        notifications = notifications.filterNot {
                                                            it.id == notification.id
                                                        }
                                                    }.onFailure {
                                                        error = it.message
                                                            ?: "Unable to delete notification."
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete notification",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
