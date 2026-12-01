package com.ledger.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.ledger.app.cloudgroup.CloudAuthManager
import com.ledger.app.cloudgroup.CloudGroupRepository
import com.ledger.app.cloudgroup.CloudSupabaseRemoteDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FeatureScreen(
    onHomeClick: () -> Unit,
    onChatClick: () -> Unit,
    onExpensesClick: () -> Unit,
    onWriteClick: () -> Unit,
    onCalculateClick: () -> Unit,
    onSalesClick: () -> Unit,
    onPlayClick: () -> Unit,
    onFeatureClick: () -> Unit,
    onLedgerClick: () -> Unit = {},
    onBusinessClick: () -> Unit = {},
    isPremium: Boolean
) {
    val context = LocalContext.current
    val auth = remember(context) { CloudAuthManager(context.applicationContext) }
    val repository = remember { CloudGroupRepository(CloudSupabaseRemoteDataSource()) }
    var query by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var online by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(refresh) {
        checking = true
        error = null
        try {
            val restored = withContext(Dispatchers.IO) { auth.restoreSession() }
            if (restored == null) {
                online = false
            } else {
                withContext(Dispatchers.IO) { repository.loadGroups() }
                online = true
            }
        } catch (e: Exception) {
            online = false
            error = e.message ?: "Unable to verify Ledger Online connection"
        } finally {
            checking = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.weight(1f).height(60.dp), singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
                    placeholder = { Text("Search", fontSize = 14.sp) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when { checking -> "Checking"; error != null -> "Retry"; online -> "Online"; else -> "Not connected" },
                                fontSize = 10.sp,
                                color = when { online -> Color(0xFF2E7D32); error != null -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }
                            )
                            IconButton(onClick = { refresh++ }, modifier = Modifier.size(34.dp)) {
                                if (checking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.CloudDone, contentDescription = "Check Ledger Online", modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            LedgerBottomNavigation(
                selectedTab = "feature", isPremium = isPremium,
                onPartiesClick = onHomeClick, onExpensesClick = onExpensesClick,
                onWriteClick = onWriteClick, onCalculateClick = onCalculateClick,
                onSalesClick = onSalesClick, onPlayClick = onPlayClick,
                onChatClick = onChatClick, onFeatureClick = onFeatureClick,
                onLedgerClick = onLedgerClick,
                onBusinessClick = onBusinessClick
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding))
    }
}
