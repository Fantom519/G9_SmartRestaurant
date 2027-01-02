package com.example.g9_smartrestaurant.ui.kitchen

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.g9_smartrestaurant.domain.calculator.BottleneckDiagnosis
import com.example.g9_smartrestaurant.domain.calculator.DishBatchSuggestion
import com.example.g9_smartrestaurant.domain.calculator.KitchenWaveTask
import com.example.g9_smartrestaurant.domain.calculator.SlaAlertLevel
import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import com.example.g9_smartrestaurant.model.UserRole
import com.example.g9_smartrestaurant.ui.components.NotificationBell
import com.example.g9_smartrestaurant.utils.NotificationHelper
import com.example.g9_smartrestaurant.viewmodel.KitchenViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

val DarkBlueHeader = Color(0xFF0F3460)
val AppBackground = Color(0xFFF4F6F9)
val RedSection = Color(0xFFE63946)
val BlueSection = Color(0xFF1D3557)
val GreenSection = Color(0xFF2A9D8F)
val AmberAlert = Color(0xFFEF6C00)

@Composable
fun KitchenQueueScreen(
    viewModel: KitchenViewModel = viewModel(),
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val orders by viewModel.orders.collectAsState()
    val smartTasks by viewModel.smartQueueTasks.collectAsState()
    val batchSuggestions by viewModel.batchSuggestions.collectAsState()
    val loadReport by viewModel.systemLoadReport.collectAsState()

    val readyOrders = remember(orders) { orders.filter { it.status == OrderStatus.READY } }

    // Bộ lọc nhanh cho Bếp: 0 = Tất cả, 1 = Đợt 1 / Ưu tiên, 2 = Sắp trễ / Quá hạn, 3 = Đã xong
    var selectedFilter by remember { mutableIntStateOf(0) }

    // Hộp thoại xác nhận đăng xuất
    var showLogoutDialog by remember { mutableStateOf(false) }

    val displayedTasks = remember(smartTasks, selectedFilter) {
        when (selectedFilter) {
            1 -> smartTasks.filter { it.waveNumber == 1 }
            2 -> smartTasks.filter { it.slaLevel != SlaAlertLevel.ON_TRACK }
            3 -> emptyList()
            else -> smartTasks
        }
    }

    var currentTime by remember { mutableStateOf(Calendar.getInstance().time) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            currentTime = Calendar.getInstance().time
        }
    }
    val timeFormat = SimpleDateFormat("HH:mm", Locale.forLanguageTag("vi-VN")).format(currentTime)
    val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.forLanguageTag("vi-VN")).format(currentTime)

    // Helper gửi thông báo chuẩn xác khi xong 1 phần hoặc xong toàn bộ đơn
    fun dispatchDishReadyNotifications(
        parentOrder: Order?,
        orderId: String,
        tableNumber: String,
        completedItems: List<OrderItem>,
        isFullOrderReady: Boolean
    ) {
        val shortCode = orderId.takeLast(6).uppercase()
        val customerUid = parentOrder?.customerId?.takeIf { it.isNotBlank() }
        val dishSummary = completedItems.joinToString { "${it.quantity}x ${it.name}" }

        if (isFullOrderReady) {
            NotificationHelper.sendNotification(
                title = "Toàn bộ món ăn đã hoàn thành!",
                message = "Đơn #$shortCode ($tableNumber) đã nấu xong toàn bộ và sẵn sàng phục vụ.",
                type = "ORDER_STATUS",
                targetRole = "CUSTOMER",
                targetUserId = customerUid,
                orderId = orderId
            )
            NotificationHelper.sendNotification(
                title = "Đơn hàng sẵn sàng tại quầy bếp",
                message = "Đơn #$shortCode ($tableNumber) đã hoàn tất toàn bộ. Vui lòng nhận món phục vụ khách!",
                type = "ORDER_STATUS",
                targetRole = "STAFF",
                orderId = orderId
            )
        } else {
            NotificationHelper.sendNotification(
                title = "Món ăn của bạn đã xong!",
                message = "Bếp vừa hoàn thành: $dishSummary ($tableNumber). Các món còn lại đang tiếp tục chế biến.",
                type = "ORDER_STATUS",
                targetRole = "CUSTOMER",
                targetUserId = customerUid,
                orderId = orderId
            )
            NotificationHelper.sendNotification(
                title = "Lên món trước - $tableNumber",
                message = "Đơn #$shortCode đã xong trước: $dishSummary. Vui lòng mang ra bàn cho khách!",
                type = "ORDER_STATUS",
                targetRole = "STAFF",
                orderId = orderId
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        // --- 1. HEADER SMART KDS + KPI ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkBlueHeader)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Bếp Việt",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            color = Color(0xFF1E4976),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "SMART KDS",
                                color = Color(0xFF90CAF9),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${loadReport.timeProfile.label} • Tải bếp ~${loadReport.estimatedBacklogMinutes} phút",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 11.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = timeFormat,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = dateFormat,
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    NotificationBell(
                        userRole = UserRole.KITCHEN,
                        iconTint = Color.White
                    )

                    IconButton(onClick = { showLogoutDialog = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "Đăng xuất",
                            tint = Color.White
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 3 Thẻ chỉ số nhanh cho Bếp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KdsHeaderStatPill(
                    label = "Đợt đang chờ",
                    value = "${smartTasks.size}",
                    accentColor = Color(0xFF64B5F6),
                    modifier = Modifier.weight(1f)
                )
                KdsHeaderStatPill(
                    label = "Món cần nấu",
                    value = "${loadReport.totalPendingDishes}",
                    accentColor = Color(0xFFFFB74D),
                    modifier = Modifier.weight(1f)
                )
                KdsHeaderStatPill(
                    label = "Gợi ý gom mẻ",
                    value = "${batchSuggestions.size}",
                    accentColor = Color(0xFF81C784),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // --- 2. THANH LỌC NHANH ---
        val urgentCount = smartTasks.count { it.slaLevel != SlaAlertLevel.ON_TRACK }
        val wave1Count = smartTasks.count { it.waveNumber == 1 }
        val filterChips = listOf(
            0 to "Tất cả (${smartTasks.size})",
            1 to "Đợt 1 / Lên trước ($wave1Count)",
            2 to "Cần gấp ($urgentCount)",
            3 to "Đã xong (${readyOrders.size})"
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filterChips.forEach { (idx, label) ->
                val isSelected = selectedFilter == idx
                val chipColor = when (idx) {
                    2 -> if (urgentCount > 0) RedSection else BlueSection
                    3 -> GreenSection
                    else -> BlueSection
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedFilter = idx },
                    label = {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = chipColor,
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFFF1F5F9),
                        labelColor = Color(0xFF334155)
                    )
                )
            }
        }

        // --- 3. DANH SÁCH ĐIỀU PHỐI & CHẾ BIẾN ---
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentPadding = PaddingValues(bottom = 60.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Chiến lược điều phối hiện tại từ thuật toán
            item {
                val isOverloaded = loadReport.diagnosis != BottleneckDiagnosis.NORMAL
                val bannerBg = if (isOverloaded) Color(0xFFFFF3E0) else Color(0xFFE3F2FD)
                val bannerBorder = if (isOverloaded) Color(0xFFFFB74D) else Color(0xFF90CAF9)
                val titleColor = if (isOverloaded) Color(0xFFE65100) else DarkBlueHeader

                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = bannerBg),
                    border = BorderStroke(1.dp, bannerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isOverloaded) Icons.Default.Bolt else Icons.Default.Restaurant,
                            contentDescription = null,
                            tint = titleColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Chiến lược Bếp: ${loadReport.diagnosis.title}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = titleColor
                            )
                            Text(
                                text = loadReport.diagnosis.recommendation,
                                fontSize = 11.sp,
                                color = Color(0xFF334155),
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }

            // Gợi ý gom mẻ nấu trùng món (Cho phép bấm Xong cả mẻ tiêu chuẩn)
            if (batchSuggestions.isNotEmpty() && selectedFilter != 3) {
                item {
                    BatchCookingBanner(
                        suggestions = batchSuggestions,
                        onCompleteBatch = { batch ->
                            val onlyStandard = !batch.canBatchCookSafely && batch.standardQuantity > 0
                            viewModel.completeBatchDish(
                                dishName = batch.dishName,
                                onlyStandardItems = onlyStandard
                            ) { order, completedItems, isFullReady ->
                                dispatchDishReadyNotifications(
                                    parentOrder = order,
                                    orderId = order.id,
                                    tableNumber = order.tableNumber,
                                    completedItems = completedItems,
                                    isFullOrderReady = isFullReady
                                )
                            }
                            val doneQty = if (onlyStandard) batch.standardQuantity else batch.totalQuantity
                            val suffix = if (onlyStandard) " (phần chuẩn)" else ""
                            Toast.makeText(
                                context,
                                "Đã hoàn thành mẻ ${doneQty}x ${batch.dishName}$suffix!",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }

            // PHẦN HÀNG ĐỢI ĐIỀU PHỐI THÔNG MINH
            if (selectedFilter != 3) {
                item {
                    SectionHeader(
                        title = "HÀNG ĐỢI CHẾ BIẾN ƯU TIÊN",
                        subtitle = "Chạm vào từng món để đánh dấu hoàn thành lẻ",
                        count = displayedTasks.size,
                        color = BlueSection
                    )
                }

                if (displayedTasks.isEmpty()) {
                    item { EmptySectionCard(message = "Không có đợt món nào đang chờ trong mục này") }
                } else {
                    itemsIndexed(displayedTasks, key = { _, task -> task.taskId }) { index, task ->
                        val parentOrder = orders.firstOrNull { it.id == task.orderId }
                        val isOrderConfirmed = parentOrder?.status == OrderStatus.CONFIRMED

                        // Lấy danh sách món của đơn này đã được tick xong trước đó
                        val alreadyDoneItems = remember(parentOrder) {
                            if (parentOrder == null) emptyList()
                            else {
                                val readySet = parentOrder.readyItemKeys.toSet()
                                parentOrder.items.filterIndexed { idx, _ ->
                                    readySet.contains("${parentOrder.id}_$idx")
                                }
                            }
                        }

                        SmartWaveTaskCard(
                            rankIndex = index + 1,
                            task = task,
                            alreadyDoneItems = alreadyDoneItems,
                            isNotStartedYet = isOrderConfirmed,
                            onStartCooking = {
                                viewModel.startWave(task)
                                val shortCode = task.orderId.takeLast(6).uppercase()
                                NotificationHelper.sendNotification(
                                    title = "Bếp đang chế biến món ăn",
                                    message = "Đơn #$shortCode (${task.tableNumber}) đã được Phòng bếp tiếp nhận.",
                                    type = "ORDER_STATUS",
                                    targetRole = "CUSTOMER",
                                    targetUserId = parentOrder?.customerId?.takeIf { it.isNotBlank() },
                                    orderId = task.orderId
                                )
                            },
                            onToggleSingleItem = { singleItem ->
                                viewModel.completeSingleItem(task.orderId, singleItem) { isFullReady ->
                                    dispatchDishReadyNotifications(
                                        parentOrder = parentOrder,
                                        orderId = task.orderId,
                                        tableNumber = task.tableNumber,
                                        completedItems = listOf(singleItem),
                                        isFullOrderReady = isFullReady
                                    )
                                    Toast.makeText(
                                        context,
                                        "✓ Xong ${singleItem.quantity}x ${singleItem.name} (${task.tableNumber})",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onCompleteWave = {
                                viewModel.completeWave(task) { isFullOrderReady ->
                                    dispatchDishReadyNotifications(
                                        parentOrder = parentOrder,
                                        orderId = task.orderId,
                                        tableNumber = task.tableNumber,
                                        completedItems = task.items,
                                        isFullOrderReady = isFullOrderReady
                                    )
                                }
                            }
                        )
                    }
                }
            }

            // PHẦN ĐƠN ĐÃ HOÀN THÀNH TOÀN BỘ
            if (selectedFilter == 0 || selectedFilter == 3) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    SectionHeader(
                        title = "ĐÃ HOÀN THÀNH (CHỜ PHỤC VỤ)",
                        subtitle = "Chuyển sang quầy ra món cho Nhân viên",
                        count = readyOrders.size,
                        color = GreenSection
                    )
                }
                if (readyOrders.isEmpty()) {
                    item { EmptySectionCard(message = "Chưa có đơn nào hoàn thành") }
                } else {
                    items(readyOrders, key = { it.id }) { order ->
                        CompletedOrderCard(order = order)
                    }
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Xác nhận đăng xuất") },
            text = { Text("Bạn có chắc chắn muốn đăng xuất khỏi tài khoản bếp?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        onLogout()
                    }
                ) {
                    Text("Đăng xuất")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }
}

@Composable
private fun KdsHeaderStatPill(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF174173),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = value,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor
            )
        }
    }
}

@Composable
private fun BatchCookingBanner(
    suggestions: List<DishBatchSuggestion>,
    onCompleteBatch: (DishBatchSuggestion) -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
        border = BorderStroke(1.dp, Color(0xFF81C784)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Layers, contentDescription = null, tint = GreenSection, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "GỢI Ý GOM MẺ NẤU TRÙNG MÓN (${suggestions.size})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1B5E20)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                suggestions.forEach { batch ->
                    val needsSplit = !batch.canBatchCookSafely && batch.hasSpecialNotes
                    val cardBorderColor = if (needsSplit) Color(0xFFFFB74D) else Color(0xFFA5D6A7)

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White,
                        border = BorderStroke(if (needsSplit) 1.5.dp else 1.dp, cardBorderColor)
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(min = 200.dp, max = 260.dp)
                                .padding(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "${batch.totalQuantity}x ${batch.dishName}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = DarkBlueHeader,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (needsSplit) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Surface(
                                        color = Color(0xFFFFF3E0),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "Tách ghi chú",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AmberAlert,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${batch.tableLabels.joinToString(", ")} • ~${batch.estimatedPrepMinutes}p",
                                fontSize = 11.sp,
                                color = Color(0xFF2E7D32)
                            )

                            // Hiển thị cảnh báo tách riêng nếu có món mang ghi chú đặc biệt
                            if (batch.hasSpecialNotes) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            color = if (needsSplit) Color(0xFFFFF8E1) else Color(0xFFE3F2FD),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (needsSplit) Color(0xFFFFCC80) else Color(0xFF90CAF9),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (needsSplit) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Default.WarningAmber,
                                                contentDescription = null,
                                                tint = AmberAlert,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Gom ${batch.standardQuantity} phần chuẩn • Tách riêng:",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFE65100)
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = "Cùng ghi chú đặc biệt (nấu chung được):",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = DarkBlueHeader
                                        )
                                    }

                                    batch.specialNotes.forEach { detail ->
                                        Text(
                                            text = "• ${detail.tableLabel} (x${detail.quantity}): ${detail.note}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = RedSection
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Chỉ hiện nút xong mẻ chuẩn nếu có ít nhất 1 phần chuẩn (hoặc tất cả cùng 1 ghi chú)
                            val canBatchComplete = !needsSplit || batch.standardQuantity > 0
                            if (canBatchComplete) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = GreenSection,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onCompleteBatch(batch) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 5.dp, horizontal = 10.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DoneAll,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (needsSplit) "Xong ${batch.standardQuantity} phần chuẩn" else "Xong mẻ này",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Tất cả phần đều có ghi chú khác nhau — vui lòng tick lẻ từng thẻ",
                                    fontSize = 10.sp,
                                    color = AmberAlert,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartWaveTaskCard(
    rankIndex: Int,
    task: KitchenWaveTask,
    alreadyDoneItems: List<OrderItem>,
    isNotStartedYet: Boolean,
    onStartCooking: () -> Unit,
    onToggleSingleItem: (OrderItem) -> Unit,
    onCompleteWave: () -> Unit
) {
    val borderColor = when (task.slaLevel) {
        SlaAlertLevel.OVERDUE -> RedSection
        SlaAlertLevel.WARNING_80 -> AmberAlert
        SlaAlertLevel.ON_TRACK -> if (task.waveNumber == 1) Color(0xFF90CAF9) else Color(0xFFE2E8F0)
    }

    val waveBadgeColor = when {
        task.slaLevel == SlaAlertLevel.OVERDUE -> RedSection
        task.slaLevel == SlaAlertLevel.WARNING_80 -> AmberAlert
        task.waveNumber == 1 -> Color(0xFF1565C0)
        else -> Color(0xFF546E7A)
    }

    val progressColor = when (task.slaLevel) {
        SlaAlertLevel.OVERDUE -> RedSection
        SlaAlertLevel.WARNING_80 -> AmberAlert
        SlaAlertLevel.ON_TRACK -> GreenSection
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = BorderStroke(if (task.slaLevel != SlaAlertLevel.ON_TRACK) 1.5.dp else 1.dp, borderColor),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Hàng 1: Thứ hạng ưu tiên (#1), Số bàn, Đợt ra món & Thời gian chờ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .background(waveBadgeColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "#$rankIndex",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = task.tableNumber,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = DarkBlueHeader
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "#${task.orderId.takeLast(6).uppercase()}",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                }

                // Hiển thị thời gian chờ & trạng thái SLA
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (task.slaLevel != SlaAlertLevel.ON_TRACK) Icons.Default.WarningAmber else Icons.Default.AccessTime,
                        contentDescription = null,
                        tint = if (task.slaLevel != SlaAlertLevel.ON_TRACK) waveBadgeColor else Color.Gray,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Chờ ${task.waitMinutes}p",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (task.slaLevel != SlaAlertLevel.ON_TRACK) waveBadgeColor else Color(0xFF475569)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Thanh tiến độ SLA Burn-Rate
            LinearProgressIndicator(
                progress = { task.burnRate.toFloat().coerceIn(0.08f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = progressColor,
                trackColor = Color(0xFFE2E8F0)
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Hàng 2: Nhãn đợt + Các thẻ lý do ưu tiên của thuật toán
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                Surface(
                    color = waveBadgeColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = task.waveTitle,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = waveBadgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                task.reasonBadges.forEach { badge ->
                    val chipColor = when {
                        badge == "Quá hạn SLA" -> RedSection
                        badge == "Sắp tới hẹn" -> AmberAlert
                        badge == "Có ghi chú riêng" -> RedSection
                        badge.contains("lưu ý ghi chú") -> AmberAlert
                        badge == "Món đầu cho bàn" -> Color(0xFF0277BD)
                        badge == "Gom mẻ" -> GreenSection
                        else -> BlueSection
                    }
                    Box(
                        modifier = Modifier
                            .background(chipColor.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = badge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = chipColor
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .background(Color(0xFFF1F5F9), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "Điểm: ${task.priorityScore} • ~${task.estimatedPrepMinutes}p",
                        fontSize = 10.sp,
                        color = Color(0xFF475569)
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = Color(0xFFE2E8F0)
            )
            // Cảnh báo ghi chú đặc biệt tổng hợp của cả đợt chế biến
            if (task.hasSpecialNotes && task.specialNoteSummaries.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .background(Color(0xFFFFEBEE), RoundedCornerShape(10.dp))
                        .border(1.dp, Color(0xFFEF9A9A), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = RedSection,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "LƯU Ý GHI CHÚ ĐẶC BIỆT",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = RedSection
                        )
                    }
                    task.specialNoteSummaries.forEach { summary ->
                        Text(
                            text = "• $summary",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFB71C1C)
                        )
                    }
                }
            }

            // Danh sách món trong đợt này (CÓ CHECKBOX TICK HOÀN THÀNH TỪNG MÓN)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                task.items.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleSingleItem(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                // Ô tick hoàn thành từng món
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.5.dp, BlueSection, RoundedCornerShape(6.dp))
                                        .background(Color.White),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Đánh dấu xong món",
                                        tint = Color(0xFFCBD5E1),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF0F172A)
                                    )
                                    if (item.notes.isNotEmpty()) {
                                        Text(
                                            text = "Ghi chú: ${item.notes}",
                                            fontSize = 11.sp,
                                            color = RedSection,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = DarkBlueHeader.copy(alpha = 0.08f)
                            ) {
                                Text(
                                    text = "x${item.quantity}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = DarkBlueHeader,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Hiển thị các món của đơn này đã được tick xong trước đó (nếu có)
            if (alreadyDoneItems.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF1F8E9), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Đã hoàn thành trước cho bàn này:",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF2E7D32)
                    )
                    alreadyDoneItems.forEach { doneItem ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = GreenSection,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "${doneItem.quantity}x ${doneItem.name}",
                                fontSize = 12.sp,
                                color = Color(0xFF558B2F),
                                textDecoration = TextDecoration.LineThrough
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Hàng nút thao tác chính của Bếp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isNotStartedYet) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = RedSection,
                        modifier = Modifier.clickable { onStartCooking() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.LocalFireDepartment,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Nhận nấu",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(AmberAlert, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Đang chế biến",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AmberAlert
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = BlueSection,
                    modifier = Modifier.clickable { onCompleteWave() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DoneAll,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (task.waveTitle.startsWith("Đợt")) "Xong cả đợt ${task.waveNumber}" else "Xong toàn bộ",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompletedOrderCard(order: Order) {
    val orderTime = remember(order.createdAt) {
        SimpleDateFormat("HH:mm", Locale.forLanguageTag("vi-VN")).format(Date(order.createdAt))
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = GreenSection.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "#${order.id.takeLast(6).uppercase()}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = GreenSection,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = order.tableNumber,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = DarkBlueHeader
                    )
                }
                Text(text = orderTime, fontSize = 12.sp, color = Color.Gray)
            }

            Spacer(modifier = Modifier.height(8.dp))

            order.items.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = item.name, fontSize = 13.sp, color = Color.DarkGray)
                    Text(text = "x${item.quantity}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String = "",
    count: Int,
    color: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color)
            .padding(vertical = 10.dp, horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = count.toString(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
fun EmptySectionCard(message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = message,
            color = Color.Gray,
            fontSize = 13.sp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            textAlign = TextAlign.Center
        )
    }
}