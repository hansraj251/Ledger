package com.ledger.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class FeatureDetail(
    val heading: String,
    val body: String
)

private data class FeatureInfo(
    val id: String,
    val icon: String,
    val title: String,
    val subtitle: String,
    val details: List<FeatureDetail>
)

private val featureCatalog = listOf(
    FeatureInfo(
        id = "party",
        icon = "📒",
        title = "Party Ledger",
        subtitle = "Track money given, received, outstanding balances and settlements.",
        details = listOf(
            FeatureDetail("You Gave and You Got", "Record money given to a party and money received from a party. Ledger automatically calculates the running balance and shows the balance direction."),
            FeatureDetail("Transactions", "Open a transaction to settle it. Long-press a transaction to edit or delete it. Eligible normal transactions can also be adjusted against each other."),
            FeatureDetail("Interest Account", "Keep interest-bearing transactions separate from principal. Review accrued interest and record interest settlements through the Interest Account."),
            FeatureDetail("EMI tracking", "Open EMI details to review the remaining amount and complete schedule. Mark an instalment fully or partially paid. Partial payments keep the remaining EMI amount tracked separately."),
            FeatureDetail("Separate balances", "The balance summary distinguishes normal outstanding principal, interest outstanding and remaining EMI amount with its interest.")
        )
    ),
    FeatureInfo(
        id = "online-party",
        icon = "🔗",
        title = "Online Party",
        subtitle = "Connect with another Ledger user and maintain a shared party ledger.",
        details = listOf(
            FeatureDetail("Connection invitation", "Invite another person by email and manage the connection request."),
            FeatureDetail("Shared ledger", "Open the connected party ledger and review shared transaction information."),
            FeatureDetail("Approval workflow", "Online transaction, settlement and interest changes use request and approval workflows so the other participant can review pending changes."),
            FeatureDetail("Interest and settlement", "Review the Online Party interest account and submit supported interest or settlement requests."),
            FeatureDetail("Notifications", "Open relevant Online Party requests from their notification deep links.")
        )
    ),
    FeatureInfo(
        id = "groups",
        icon = "👥",
        title = "Groups & Shared Expenses",
        subtitle = "Record group spending and understand each member’s share.",
        details = listOf(
            FeatureDetail("Members and expenses", "Create a group, add members and record shared expenses. Select who paid and enter the amount contributed by each member."),
            FeatureDetail("Flexible split types", "Equal divides an expense equally, Custom lets you enter each member’s amount, and Share allocates the expense using member shares."),
            FeatureDetail("Default member shares", "Long-press a member to save a usual share. Selecting the Share split type can fill saved shares automatically."),
            FeatureDetail("Member balances", "Member details show total share, amount paid, balance and the expenses in which that member participates."),
            FeatureDetail("Settlement and reports", "Settle a member’s balance and download an individual member PDF report.")
        )
    ),
    FeatureInfo(
        id = "online-groups",
        icon = "🌐",
        title = "Online Groups",
        subtitle = "Manage shared expenses, member contributions and group settlements online.",
        details = listOf(
            FeatureDetail("Group and member management", "Create online groups, manage group details and review participating members."),
            FeatureDetail("Shared expenses", "Record group expenses with date, category, note and payment details."),
            FeatureDetail("Flexible expense splitting", "Equal divides an expense equally, Custom lets you enter each member's amount, and Share allocates the expense using member shares."),
            FeatureDetail("Payment details", "Record who paid and review member-wise Cash or Online payment contributions."),
            FeatureDetail("Member balances", "Review member-wise expense shares, payments, outstanding balances and pairwise dues."),
            FeatureDetail("Settlements", "Submit and review settlement requests against outstanding group balances."),
            FeatureDetail("Approval workflow", "Review supported expense and settlement requests through the group approval workflow.")
        )
    ),
    FeatureInfo(
        id = "expenses",
        icon = "🧾",
        title = "Daily Expenses",
        subtitle = "Record everyday spending, organise it and review totals by period.",
        details = listOf(
            FeatureDetail("Expense records", "Add day-to-day expenses and keep the amount and supporting details in one place."),
            FeatureDetail("Categories", "Use available categories or create custom categories for the way you track spending."),
            FeatureDetail("Custom category defaults", "Configure a quantity type and default price. When recording an expense, quantity and price can calculate the amount and help fill the note."),
            FeatureDetail("Search and date filters", "Search expense records and review Today, This Month or This Year. Month and year selection is also available where applicable."),
            FeatureDetail("Expense reports", "Open reports to review All Time or a selected year, including expense records and totals.")
        )
    ),
    FeatureInfo(
        id = "reports",
        icon = "📊",
        title = "Reports & Activity",
        subtitle = "Review records and summaries across the app.",
        details = listOf(
            FeatureDetail("Party reports", "Open reports for all parties or select an individual party."),
            FeatureDetail("Group reports", "Choose a group and review reports for all members or a selected member."),
            FeatureDetail("Daily expense reports", "Review daily expense reports for All Time or a selected year."),
            FeatureDetail("Activity", "Open the Activity screen to review recorded activity.")
        )
    ),
    FeatureInfo(
        id = "staff",
        icon = "🧑‍💼",
        title = "Staff & Salary Management",
        subtitle = "Maintain staff profiles, salary history and related payments.",
        details = listOf(
            FeatureDetail("Staff profiles", "Store staff name, mobile number, role, joining date and starting monthly salary."),
            FeatureDetail("Salary revisions", "Record salary changes with an effective date and note, and review the salary revision history."),
            FeatureDetail("Salary payments", "Record payments with amount, date, payment mode and optional note. Review payments by salary month and year."),
            FeatureDetail("Advances, bonus and allowances", "Track staff advances and their adjustments separately. Record bonuses and allowances with dates and notes."),
            FeatureDetail("Deductions and breakdown", "Record, edit or delete salary deductions, subject to the remaining-salary limit. Review the salary breakdown and remaining salary.")
        )
    ),
    FeatureInfo(
        id = "attendance",
        icon = "📅",
        title = "Online Attendance",
        subtitle = "Manage workplace attendance with location and approval settings.",
        details = listOf(
            FeatureDetail("Workplace location", "Configure a workplace GPS location and an attendance radius in metres."),
            FeatureDetail("Verification modes", "Use an approval-required flow or GPS-based auto approval, according to the workplace settings."),
            FeatureDetail("Attendance review", "Review attendance reports and refresh the report data."),
            FeatureDetail("Invitations and access", "The attendance workflow includes workplace invitations and access management for participating staff.")
        )
    ),
    FeatureInfo(
        id = "sales",
        icon = "🛍️",
        title = "Sales & Purchases",
        subtitle = "Record business sales and purchase entries with monthly summaries.",
        details = listOf(
            FeatureDetail("Sales entries", "Record and review sales entries and see the current month’s sales total and entry count."),
            FeatureDetail("GST collected", "Review GST collected from the recorded sales for the selected monthly summary."),
            FeatureDetail("Purchase entries", "Record and review purchase entries and see the current month’s purchase total and entry count."),
            FeatureDetail("GST paid", "Review GST paid on recorded purchases in the monthly summary.")
        )
    ),
    FeatureInfo(
        id = "stock-orders",
        icon = "📦",
        title = "Stock & Orders",
        subtitle = "Monitor items, stock movements and supplier purchase orders.",
        details = listOf(
            FeatureDetail("Stock items", "Maintain an item list and review total item count and low-stock indicators."),
            FeatureDetail("Stock movements", "Manage stock movements so item quantities can be monitored."),
            FeatureDetail("Supplier connections", "Use the supply area to manage supplier or buyer connections and related invitations."),
            FeatureDetail("Purchase orders", "Create purchase orders and review order status and item-wise quantities, including requested, supplier and approved quantities where available."),
            FeatureDetail("PDF orders", "Generate a purchase-order PDF for sharing or record keeping.")
        )
    ),
    FeatureInfo(
        id = "chat",
        icon = "💬",
        title = "Chat & Messaging",
        subtitle = "Communicate with people and manage group conversations.",
        details = listOf(
            FeatureDetail("Conversations", "Use one-to-one conversations and group chats to communicate with connected people."),
            FeatureDetail("Message requests", "Review incoming message or group invitations and accept or decline requests."),
            FeatureDetail("Messages and attachments", "Send messages and view supported message attachments, including PDF items."),
            FeatureDetail("Group management", "View group members, update group details, invite members and manage member roles or access where permitted."),
            FeatureDetail("Profile", "Maintain the display name and profile information used across Chat and connected experiences.")
        )
    ),
    FeatureInfo(
        id = "find",
        icon = "🔎",
        title = "Find",
        subtitle = "Discover properties, other items and services listed by the community.",
        details = listOf(
            FeatureDetail("Properties", "Explore property listings and browse available residential and commercial options."),
            FeatureDetail("Other Items", "Discover products and other items listed by users across different categories."),
            FeatureDetail("Services", "Discover services offered by listed businesses, including online services and services available at a business or customer location."),
            FeatureDetail("Search and filters", "Search properties, other items and services. Narrow results using available filters such as category, location, type and price; service results also support service-specific location filters."),
            FeatureDetail("Listing and service details", "View descriptions, photos, pricing or quote information and location details. Service pages can also show business information, ratings and customer reviews."),
            FeatureDetail("Enquiries", "Send an enquiry about a service to its provider through Ledger Chat."),
            FeatureDetail("Post listings", "Add a property or list other items. To offer services, create a business profile and submit service listings through Add Services; submitted service listings go through admin approval."),
            FeatureDetail("Saved listings", "Save listings and revisit them later."),
            FeatureDetail("My Listings & Services", "Manage the properties and other items you have posted. Manage business profiles and service listings separately through Add Services."),
            FeatureDetail("Alerts", "View marketplace notifications and listing-related alerts.")
        )
    ),
    FeatureInfo(
        id = "notes",
        icon = "📝",
        title = "Notes & Tasks",
        subtitle = "Keep notes and organise tasks with reminders.",
        details = listOf(
            FeatureDetail("Notes", "Create notes, search saved notes and pin important notes for easier access."),
            FeatureDetail("Tasks", "Create tasks, mark them complete and keep optional task details."),
            FeatureDetail("Reminders", "Set a reminder time for a task and choose a repeat rule when needed."),
            FeatureDetail("Manage records", "Review, select and delete notes or tasks.")
        )
    ),
    FeatureInfo(
        id = "calculator",
        icon = "🧮",
        title = "Calculators",
        subtitle = "19 useful calculators for loans, investments, savings, business and everyday financial calculations.",
        details = listOf(
            FeatureDetail("Loans", "EMI Calculator and Loan Eligibility to estimate monthly instalments and borrowing capacity."),
            FeatureDetail("Investments", "SIP Calculator, Step-up SIP, Lumpsum Calculator, SWP Calculator and CAGR Calculator to plan investments and track potential returns."),
            FeatureDetail("Savings", "FD Calculator, RD Calculator and PPF Calculator to estimate maturity values and savings growth."),
            FeatureDetail("Business", "GST Calculator, Discount Calculator, Profit & Loss and Profit Margin to handle everyday business calculations."),
            FeatureDetail("Everyday Finance", "Simple Interest, Compound Interest, Percentage, Average and Inflation Calculator for common financial calculations.")
        )
    ),
    FeatureInfo(
        id = "backup",
        icon = "☁️",
        title = "Backup & Sync",
        subtitle = "Protect ledger data with the available backup and sync options.",
        details = listOf(
            FeatureDetail("Google Drive connection", "Connect a Google Drive account for the app’s backup workflow."),
            FeatureDetail("Automatic sync", "When Auto Sync is enabled, supported data changes can trigger automatic backup synchronisation."),
            FeatureDetail("Backup and restore", "Use the available backup and restore controls to protect or recover app data. Check the selected backup destination and connected account before restoring.")
        )
    ),
    FeatureInfo(
        id = "play",
        icon = "🎮",
        title = "Play",
        subtitle = "A collection of casual, puzzle and multiplayer games.",
        details = listOf(
            FeatureDetail("Tic Tac Toe", "Play online multiplayer Tic Tac Toe on 3×3 and 4×4 boards."),
            FeatureDetail("Sudoku", "Play an offline number-logic puzzle with difficulty levels from Easy to Expert."),
            FeatureDetail("Arrow Maze", "Solve arrow-based maze puzzles in single-player offline mode or multiplayer on a shared 10×7 online board."),
            FeatureDetail("Sliding Escape", "Solve sliding block logic puzzles across multiple levels, playable offline."),
            FeatureDetail("Block Puzzle", "Play the classic block puzzle game."),
            FeatureDetail("Norse Dice Arena", "Enter online Viking dice battles, including private rooms and random matches.")
        )
    ),
)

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
    onPropertyClick: () -> Unit = {},
    onReadClick: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    isPremium: Boolean
) {
    var query by rememberSaveable { mutableStateOf("") }
    var expandedFeatureId by rememberSaveable { mutableStateOf<String?>(null) }
    var openSettingsRequest by remember { mutableStateOf(false) }

    val filteredFeatures = remember(query) {
        val normalized = query.trim()
        if (normalized.isEmpty()) {
            featureCatalog
        } else {
            featureCatalog.filter { feature ->
                feature.title.contains(normalized, ignoreCase = true) ||
                    feature.subtitle.contains(normalized, ignoreCase = true) ||
                    feature.details.any { detail ->
                        detail.heading.contains(normalized, ignoreCase = true) ||
                            detail.body.contains(normalized, ignoreCase = true)
                    }
            }
        }
    }

    Scaffold(
        containerColor = Color(0xFFF5F7FA),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 6.dp)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f).height(60.dp),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        placeholder = { Text("Search features", color = Color(0xFF98A2B3)) },
                        leadingIcon = {
                            Text("⌕", color = Color(0xFF667085), fontSize = 24.sp)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF172033),
                            unfocusedTextColor = Color(0xFF172033),
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            focusedBorderColor = Color(0xFFB8C7DD),
                            unfocusedBorderColor = Color(0xFFE4E9F0),
                            cursorColor = Color(0xFF2563EB)
                        )
                    )
                    androidx.compose.material3.IconButton(
                        onClick = { openSettingsRequest = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Text(
                            text = "⚙",
                            color = Color(0xFF344054),
                            fontSize = 24.sp
                        )
                    }
                }
            }
        },
        bottomBar = {
            LedgerBottomNavigation(
                selectedTab = "feature",
                isPremium = isPremium,
                onPartiesClick = onHomeClick,
                onExpensesClick = onExpensesClick,
                onWriteClick = onWriteClick,
                onCalculateClick = onCalculateClick,
                onSalesClick = onSalesClick,
                onPlayClick = onPlayClick,
                onChatClick = onChatClick,
                onFeatureClick = onFeatureClick,
                onLedgerClick = onLedgerClick,
                onBusinessClick = onBusinessClick,
                onPropertyClick = onPropertyClick,
                onReadClick = onReadClick,
                openFooterSettings = openSettingsRequest,
                onFooterSettingsRequestHandled = { openSettingsRequest = false }
            )
        }
    ) { padding ->
        if (filteredFeatures.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No matching features found.",
                    color = Color(0xFF667085),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = 22.dp
                ),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                items(filteredFeatures, key = { it.id }) { feature ->
                    FeaturePremiumCard(
                        feature = feature,
                        expanded = expandedFeatureId == feature.id,
                        onClick = {
                            expandedFeatureId =
                                if (expandedFeatureId == feature.id) null else feature.id
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturePremiumCard(
    feature: FeatureInfo,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (expanded) Color(0xFFB9CCEA) else Color(0xFFE8EDF3)),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (expanded) 3.dp else 1.dp
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(15.dp),
                    color = Color(0xFFF0F5FF)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(feature.icon, fontSize = 23.sp)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        feature.title,
                        color = Color(0xFF182230),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        feature.subtitle,
                        color = Color(0xFF667085),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = if (expanded) 4 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (expanded) Color(0xFFEAF1FF) else Color(0xFFF4F6F8)
                ) {
                    Text(
                        if (expanded) "−" else "+",
                        color = Color(0xFF315D9B),
                        fontSize = 20.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(1.dp),
                        color = Color(0xFFEEF1F5)
                    ) {}
                    Text(
                        "What you can do",
                        color = Color(0xFF315D9B),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 14.dp, bottom = 10.dp)
                    )
                    feature.details.forEachIndexed { index, detail ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = if (index == feature.details.lastIndex) 0.dp else 12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Surface(
                                    modifier = Modifier.padding(top = 6.dp).size(7.dp),
                                    shape = CircleShape,
                                    color = Color(0xFF5B83C2)
                                ) {}
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        detail.heading,
                                        color = Color(0xFF27364B),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        detail.body,
                                        color = Color(0xFF667085),
                                        style = MaterialTheme.typography.bodySmall,
                                        lineHeight = 19.sp,
                                        modifier = Modifier.padding(top = 3.dp)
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
