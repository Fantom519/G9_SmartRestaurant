package com.example.g9_smartrestaurant.ui.customer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.g9_smartrestaurant.domain.calculator.SlaAlertLevel
import com.example.g9_smartrestaurant.domain.calculator.SmartQueueEngine
import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.repository.OrderRepository
import com.example.g9_smartrestaurant.ui.theme.BgLight
import com.example.g9_smartrestaurant.ui.theme.BluePrimary
import kotlinx.coroutines.delay
import java.text.DecimalFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderTrackingScreen(
    orderId: String,
    onNavigateBack: () -> Unit
) {
    val repository = remember { OrderRepository() }
    val formatter = remember { DecimalFormat("#,###đ") }

    var order by remember { mutableStateOf<Order?>(null) }
    var activeOrders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var menuPrepMap by remember { mutableStateOf(emptyMap<String, Int>()) }
    var isLoading by remember { mutableStateOf(true) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Cập nhật đồng hồ mỗi 15 giây để ETA tự điều chỉnh theo thời gian thực
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    LaunchedEffect(orderId) {
        if (orderId.isNotBlank()) {
            repository.observeOrderById(orderId).collect { result ->
                order = result
                isLoading = false
            }
        } else {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) {
        repository.observeActiveOrders().collect { list ->
            activeOrders = list
        }
    }

    LaunchedEffect(Unit) {
        repository.observeMenuPrepTimes().collect { map ->
            menuPrepMap = map
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Theo dõi đơn hàng", fontWeight = FontWeight.Bold, color = BluePrimary) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại", tint = BluePrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgLight)
            )
        },
        containerColor = BgLight
    ) { innerPadding ->
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BluePrimary)
            }
        } else if (order == null) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Text("Không tìm thấy dữ liệu đơn hàng", color = Color.Gray)
            }
        } else {
            val currentOrder = order!!
            val statusStr = try { currentOrder.status.name } catch (e: Exception) { currentOrder.status.toString() }

            val currentStep = when {
                statusStr.contains("COMPLETED", ignoreCase = true) || statusStr.contains("SERVED", ignoreCase = true) || statusStr.contains("READY", ignoreCase = true) -> 4
                statusStr.contains("PREPARING", ignoreCase = true) || statusStr.contains("COOKING", ignoreCase = true) -> 3
                statusStr.contains("CONFIRMED", ignoreCase = true) -> 2
                else -> 1
            }

            val occupiedCount = activeOrders.map { it.tableNumber }.distinct().count()
            val etaInfo = remember(currentOrder, activeOrders, menuPrepMap, nowMillis) {
                SmartQueueEngine.calculateCustomerOrderEta(
                    targetOrder = currentOrder,
                    allOrders = activeOrders,
                    occupiedTablesCount = occupiedCount,
                    totalTablesCount = 12,
                    menuPrepTimeMap = menuPrepMap,
                    nowMillis = nowMillis
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp)
            ) {
                // Khối Thanh Trạng Thái Tiến Trình (Timeline)
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Bàn: ${currentOrder.tableNumber.ifBlank { "Bàn 101" }}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("#${currentOrder.id.takeLast(6).uppercase()}", color = Color.Gray, fontSize = 13.sp)
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        val steps = listOf("Đã đặt", "Đã duyệt", "Đang nấu", "Xong món")
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            steps.forEachIndexed { index, title ->
                                val stepNumber = index + 1
                                val isDone = stepNumber <= currentStep

                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(
                                                color = if (isDone) BluePrimary else Color(0xFFE0E0E0),
                                                shape = CircleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isDone) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = title,
                                        fontSize = 11.sp,
                                        color = if (isDone) BluePrimary else Color.Gray,
                                        fontWeight = if (isDone) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Thẻ Dự kiến hoàn thành thông minh (Dynamic ETA & SLA)
                val etaCardColor = when {
                    currentStep == 4 -> Color(0xFFE8F5E9)
                    etaInfo.slaLevel == SlaAlertLevel.OVERDUE -> Color(0xFFFFEBEE)
                    etaInfo.slaLevel == SlaAlertLevel.WARNING_80 -> Color(0xFFFFF3E0)
                    else -> Color(0xFFE3F2FD)
                }
                val etaAccentColor = when {
                    currentStep == 4 -> Color(0xFF2E7D32)
                    etaInfo.slaLevel == SlaAlertLevel.OVERDUE -> Color(0xFFC62828)
                    etaInfo.slaLevel == SlaAlertLevel.WARNING_80 -> Color(0xFFE65100)
                    else -> BluePrimary
                }

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = etaCardColor),
                    border = BorderStroke(1.dp, etaAccentColor.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            tint = etaAccentColor,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (currentStep == 4) {
                                    "Hoàn tất phục vụ"
                                } else {
                                    "Dự kiến hoàn thành: ~${etaInfo.estimatedRemainingMinutes} phút"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = etaAccentColor
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = etaInfo.statusMessage,
                                fontSize = 12.sp,
                                color = Color(0xFF334155),
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text("Món đã gọi & Tiến độ từng món", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.Black)
                Spacer(modifier = Modifier.height(8.dp))

                // Danh sách món ăn kèm trạng thái hoàn thành từng đợt
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    LazyColumn(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(currentOrder.items) { index, item ->
                            val isItemReady = currentStep == 4 ||
                                    currentOrder.readyItemKeys.contains("${currentOrder.id}_$index")

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${item.quantity}x ${item.name}", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    if (item.notes.isNotBlank()) {
                                        Text("Ghi chú: ${item.notes}", fontSize = 12.sp, color = Color.Gray)
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (isItemReady) Color(0xFFE8F5E9) else Color(0xFFF1F5F9)
                                    ) {
                                        Text(
                                            text = if (isItemReady) "✓ Đã xong món" else if (currentStep >= 3) "Đang chế biến" else "Đang chờ bếp",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isItemReady) Color(0xFF2E7D32) else Color(0xFF64748B),
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(formatter.format(item.price * item.quantity), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tổng thanh toán", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(formatter.format(currentOrder.total), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = BluePrimary)
                    }
                }
            }
        }
    }
}