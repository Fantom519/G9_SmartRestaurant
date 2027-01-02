package com.example.g9_smartrestaurant.ui.manager

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.g9_smartrestaurant.domain.calculator.BottleneckDiagnosis
import com.example.g9_smartrestaurant.domain.calculator.SmartQueueEngine
import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val NavyDark = Color(0xFF0F3460)
private val BlueChart = Color(0xFF1D3557)
private val PeakOrange = Color(0xFFEF6C00)
private val PeakRed = Color(0xFFE63946)
private val SafeGreen = Color(0xFF2A9D8F)

@Composable
fun RushHourAnalyticsSection(
    allOrders: List<Order>,
    totalTablesCount: Int = 20,
    menuPrepTimeMap: Map<String, Int> = emptyMap(),
    modifier: Modifier = Modifier
) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    // Mốc 00:00:00 đầu ngày hôm nay
    val startOfToday = remember(nowMillis) {
        Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    val todayDateLabel = remember(startOfToday) {
        SimpleDateFormat("dd/MM/yyyy", Locale.forLanguageTag("vi-VN")).format(Date(startOfToday))
    }

    // Chỉ lấy dữ liệu đơn hàng phát sinh trong ngày hôm nay
    val todayOrders = remember(allOrders, startOfToday) {
        allOrders.filter { it.createdAt >= startOfToday }
    }

    val occupiedTablesCount = remember(allOrders) {
        allOrders
            .filter {
                it.status == OrderStatus.SERVED ||
                        it.status == OrderStatus.PLACED ||
                        it.status == OrderStatus.CONFIRMED ||
                        it.status == OrderStatus.PREPARING ||
                        it.status == OrderStatus.READY
            }
            .mapNotNull { it.tableNumber.filter { ch -> ch.isDigit() }.toIntOrNull() }
            .filter { it in 1..20 }
            .distinct()
            .count()
    }

    val loadReport = remember(todayOrders, occupiedTablesCount, totalTablesCount, menuPrepTimeMap, nowMillis) {
        SmartQueueEngine.diagnoseSystemLoad(
            orders = todayOrders,
            occupiedTablesCount = occupiedTablesCount,
            totalTablesCount = totalTablesCount,
            menuPrepTimeMap = menuPrepTimeMap,
            nowMillis = nowMillis
        )
    }

    val hourlyStats = remember(todayOrders, nowMillis) {
        SmartQueueEngine.analyzeHourlyTraffic(
            orders = todayOrders,
            targetDateMillis = nowMillis
        )
    }

    var selectedHourStat by remember(hourlyStats) {
        mutableStateOf(
            hourlyStats.maxByOrNull { it.orderCount }?.takeIf { it.orderCount > 0 }
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // --- PHẦN 1: CHẨN ĐOÁN TẢI HỆ THỐNG & NGUYÊN NHÂN NGHẼN ---
        val (cardBg, accentColor, statusIcon) = when (loadReport.diagnosis) {
            BottleneckDiagnosis.NORMAL -> Triple(Color.White, SafeGreen, Icons.Default.CheckCircle)
            BottleneckDiagnosis.HIGH_TRAFFIC -> Triple(Color(0xFFFFF8E1), PeakOrange, Icons.Default.Bolt)
            BottleneckDiagnosis.HIGH_COMPLEXITY -> Triple(Color(0xFFFFF3E0), PeakOrange, Icons.Default.WarningAmber)
            BottleneckDiagnosis.CRITICAL_DUAL -> Triple(Color(0xFFFFEBEE), PeakRed, Icons.Default.WarningAmber)
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = cardBg),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Chẩn đoán vận hành hôm nay ($todayDateLabel)",
                                fontSize = 11.sp,
                                color = Color.Gray,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = loadReport.diagnosis.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NavyDark.copy(alpha = 0.08f)
                    ) {
                        Text(
                            text = loadReport.timeProfile.label,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = NavyDark,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagnosticMetricChip(
                        label = "Lấp đầy bàn",
                        value = "${loadReport.tableOccupancyPercent}%",
                        subLabel = "$occupiedTablesCount/$totalTablesCount bàn",
                        highlight = loadReport.tableOccupancyPercent >= 70,
                        modifier = Modifier.weight(1f)
                    )
                    DiagnosticMetricChip(
                        label = "Độ nặng/đơn",
                        value = "${loadReport.avgMinutesPerOrder}p",
                        subLabel = "${loadReport.totalPendingDishes} món chờ",
                        highlight = loadReport.avgMinutesPerOrder >= 25,
                        modifier = Modifier.weight(1f)
                    )
                    DiagnosticMetricChip(
                        label = "Tồn đọng bếp",
                        value = "~${loadReport.estimatedBacklogMinutes}p",
                        subLabel = "${loadReport.recent15MinOrders} đơn/15p",
                        highlight = loadReport.estimatedBacklogMinutes >= 25,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = NavyDark,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = loadReport.diagnosis.recommendation,
                        fontSize = 12.sp,
                        color = Color(0xFF1E293B),
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // --- PHẦN 2: BIỂU ĐỒ LƯU LƯỢNG TRONG NGÀY (08:00 - 22:00) ---
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Lưu lượng theo giờ hôm nay ($todayDateLabel)",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = NavyDark
                        )
                        Text(
                            text = "Mốc cao điểm: ≥ 8 đơn/giờ hoặc ≥ 40 món/giờ",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(color = PeakRed, text = "Khung giờ cao điểm")
                    LegendDot(color = BlueChart, text = "Giờ tiêu chuẩn")
                }

                Spacer(modifier = Modifier.height(14.dp))

                val maxOrders = max(1, hourlyStats.maxOfOrNull { it.orderCount } ?: 1)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    hourlyStats.forEach { stat ->
                        val isSelected = selectedHourStat?.hour == stat.hour
                        val barFraction = if (stat.orderCount == 0) {
                            0.06f
                        } else {
                            (stat.orderCount.toFloat() / maxOrders.toFloat()).coerceIn(0.15f, 1f)
                        }

                        val barColor = when {
                            stat.orderCount == 0 -> Color(0xFFE2E8F0)
                            stat.isPeakHour -> PeakRed
                            else -> BlueChart
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable { selectedHourStat = stat },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            if (stat.orderCount > 0) {
                                Text(
                                    text = stat.orderCount.toString(),
                                    fontSize = 9.sp,
                                    fontWeight = if (stat.isPeakHour || isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (stat.isPeakHour) PeakRed else Color.DarkGray
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(barFraction * 0.78f)
                                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                    .background(
                                        if (isSelected) barColor else barColor.copy(alpha = 0.85f)
                                    )
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            Text(
                                text = "${stat.hour}h",
                                fontSize = 8.sp,
                                fontWeight = if (stat.isPeakHour || isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (stat.isPeakHour) PeakRed else Color.Gray,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (todayOrders.isEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Chưa có đơn hàng nào phát sinh trong ngày hôm nay.",
                        fontSize = 12.sp,
                        color = Color.Gray,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                } else {
                    selectedHourStat?.let { stat ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (stat.isPeakHour) Color(0xFFFFEBEE) else Color(0xFFF1F5F9),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.AccessTime,
                                        contentDescription = null,
                                        tint = if (stat.isPeakHour) PeakRed else NavyDark,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Khung ${stat.label} - ${String.format("%02d:00", stat.hour + 1)}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = NavyDark
                                    )
                                }
                                Text(
                                    text = "${stat.orderCount} đơn • ${stat.dishCount} món" +
                                            if (stat.isPeakHour) " (Cao điểm)" else "",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (stat.isPeakHour) PeakRed else Color(0xFF334155)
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
private fun DiagnosticMetricChip(
    label: String,
    value: String,
    subLabel: String,
    highlight: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.White,
        border = BorderStroke(
            width = 1.dp,
            color = if (highlight) PeakOrange.copy(alpha = 0.5f) else Color(0xFFE2E8F0)
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = label, fontSize = 10.sp, color = Color.Gray)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (highlight) PeakOrange else NavyDark
            )
            Text(text = subLabel, fontSize = 10.sp, color = Color(0xFF64748B))
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = text, fontSize = 11.sp, color = Color(0xFF475569))
    }
}