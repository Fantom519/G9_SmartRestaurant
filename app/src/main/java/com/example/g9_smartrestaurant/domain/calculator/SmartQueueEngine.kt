package com.example.g9_smartrestaurant.domain.calculator

import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hồ sơ vận hành theo khung giờ kinh doanh (09:00 - 22:00)
 */
enum class OperatingTimeProfile(val label: String, val description: String) {
    PRE_PEAK_PREP(
        label = "Chuẩn bị cao điểm",
        description = "Sắp tới khung giờ đông khách, bếp nên chuẩn bị sẵn nguyên liệu món bán chạy."
    ),
    LUNCH_PEAK(
        label = "Cao điểm trưa (11:00 - 12:00)",
        description = "Khách ăn trưa cần phục vụ nhanh. Ưu tiên gom mẻ nấu trùng món và giải phóng đơn gọn."
    ),
    DINNER_PEAK(
        label = "Cao điểm tối (18:00 - 20:00)",
        description = "Nhiều nhóm khách đặt đơn lớn. Kích hoạt chia đợt để bàn nào cũng sớm có món đầu."
    ),
    NORMAL(
        label = "Khung giờ tiêu chuẩn",
        description = "Lưu lượng ổn định, cân bằng giữa tốc độ ra món và thứ tự đặt."
    )
}

/**
 * Chẩn đoán nguyên nhân gây nghẽn hệ thống
 */
enum class BottleneckDiagnosis(
    val title: String,
    val recommendation: String,
    val rushMultiplier: Double
) {
    NORMAL(
        title = "Vận hành ổn định",
        recommendation = "Tốc độ bếp và phục vụ đang đáp ứng tốt lượng khách hiện tại.",
        rushMultiplier = 1.0
    ),
    HIGH_TRAFFIC(
        title = "Quá tải do Đông khách (Nhiều bàn)",
        recommendation = "Bật chế độ Gom mẻ nấu trùng món ở Bếp và tăng cường nhân viên bưng bê.",
        rushMultiplier = 1.2
    ),
    HIGH_COMPLEXITY(
        title = "Quá tải do Đơn lớn (Nhiều món phức tạp)",
        recommendation = "Áp dụng Chia đợt ra món đầu (First-Bite) và ưu tiên khe cho đơn nhỏ.",
        rushMultiplier = 1.35
    ),
    CRITICAL_DUAL(
        title = "Cao điểm kép (Đông bàn & Ngập món)",
        recommendation = "Kích hoạt Menu Cao Điểm, hạn chế món nấu lâu (>25p) và ưu tiên đơn sắp trễ hẹn.",
        rushMultiplier = 1.5
    )
}

/**
 * Mức cảnh báo trễ hẹn (SLA)
 */
enum class SlaAlertLevel {
    ON_TRACK,    // BurnRate < 0.80 (Xanh)
    WARNING_80,  // 0.80 <= BurnRate <= 1.00 (Vàng - Sắp tới hẹn)
    OVERDUE      // BurnRate > 1.00 (Đỏ - Quá giờ dự kiến)
}

data class SystemLoadReport(
    val timeProfile: OperatingTimeProfile,
    val diagnosis: BottleneckDiagnosis,
    val activeOrderCount: Int,
    val totalPendingDishes: Int,
    val estimatedBacklogMinutes: Int,
    val tableOccupancyPercent: Int,
    val avgMinutesPerOrder: Int,
    val recent15MinOrders: Int
)

data class DishBatchSuggestion(
    val dishName: String,
    val totalQuantity: Int,
    val orderCount: Int,
    val tableLabels: List<String>,
    val estimatedPrepMinutes: Int
)

data class KitchenWaveTask(
    val taskId: String,
    val orderId: String,
    val tableNumber: String,
    val waveNumber: Int,           // 1: Đợt lên món đầu (hoặc đơn tiêu chuẩn), 2: Đợt món chính còn lại
    val waveTitle: String,         // VD: "Đợt 1: Lên món đầu" | "Đợt 2: Món chính" | "Đơn nhanh"
    val items: List<OrderItem>,
    val estimatedPrepMinutes: Int,
    val priorityScore: Int,
    val waitMinutes: Int,
    val burnRate: Double,
    val slaLevel: SlaAlertLevel,
    val reasonBadges: List<String> // VD: ["Món đầu cho bàn", "Gom mẻ", "Sắp trễ hẹn"]
)

data class CustomerOrderEtaInfo(
    val orderId: String,
    val estimatedRemainingMinutes: Int,
    val initialExpectedMinutes: Int,
    val elapsedMinutes: Int,
    val burnRate: Double,
    val slaLevel: SlaAlertLevel,
    val statusMessage: String,
    val isPeakHour: Boolean
)

data class HourlyTrafficStat(
    val hour: Int,                 // 9..21
    val label: String,             // "11:00"
    val orderCount: Int,
    val dishCount: Int,
    val isPeakHour: Boolean
)

object SmartQueueEngine {

    private const val DEFAULT_DISH_PREP_MIN = 10
    private const val LARGE_ORDER_ITEM_THRESHOLD = 4
    private const val LARGE_ORDER_PREP_THRESHOLD = 20

    private fun getStartOfDayMillis(timeMillis: Long): Long {
        return Calendar.getInstance().apply {
            this.timeInMillis = timeMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /**
     * 1. Xác định hồ sơ khung giờ hiện tại (09:00 - 22:00)
     */
    fun detectOperatingProfile(nowMillis: Long = System.currentTimeMillis()): OperatingTimeProfile {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val totalMinutes = hour * 60 + minute

        return when {
            // 10:45 - 10:59 hoặc 17:45 - 17:59: Nhắc chuẩn bị trước cao điểm 15 phút
            totalMinutes in (10 * 60 + 45)..(10 * 60 + 59) ||
                    totalMinutes in (17 * 60 + 45)..(17 * 60 + 59) -> OperatingTimeProfile.PRE_PEAK_PREP

            // 11:00 - 12:00: Cao điểm trưa
            hour == 11 -> OperatingTimeProfile.LUNCH_PEAK

            // 18:00 - 20:00: Cao điểm tối
            hour in 18..19 -> OperatingTimeProfile.DINNER_PEAK

            else -> OperatingTimeProfile.NORMAL
        }
    }

    /**
     * 2. Chẩn đoán tải hệ thống & nguyên nhân nghẽn TRONG NGÀY (Quy mô 20 bàn)
     */
    fun diagnoseSystemLoad(
        orders: List<Order>,
        occupiedTablesCount: Int,
        totalTablesCount: Int = 20,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        kitchenStations: Int = 2,
        nowMillis: Long = System.currentTimeMillis()
    ): SystemLoadReport {
        val profile = detectOperatingProfile(nowMillis)
        val startOfDay = getStartOfDayMillis(nowMillis)

        // Chỉ tính các đơn ĐÃ XÁC NHẬN chuyển xuống bếp trong ngày hôm nay
        val todayOrders = orders.filter { it.createdAt >= startOfDay }
        val activeOrders = todayOrders.filter {
            it.status == OrderStatus.CONFIRMED ||
                    it.status == OrderStatus.PREPARING
        }

        val totalDishes = activeOrders.sumOf { order -> order.items.sumOf { it.quantity } }
        val totalWorkMinutes = activeOrders.sumOf { order ->
            estimateOrderRawPrepMinutes(order, menuPrepTimeMap)
        }

        val safeStations = max(1, kitchenStations)
        val backlogMinutes = ceil(totalWorkMinutes.toDouble() / safeStations).toInt()
        val avgMinutesPerOrder = if (activeOrders.isNotEmpty()) {
            (totalWorkMinutes.toDouble() / activeOrders.size).roundToInt()
        } else 0

        val safeTotalTables = max(1, totalTablesCount)
        val occupancyPercent = ((occupiedTablesCount.toDouble() / safeTotalTables) * 100)
            .roundToInt()
            .coerceIn(0, 100)

        val fifteenMinsAgo = nowMillis - 15 * 60_000L
        val recent15mCount = todayOrders.count {
            it.createdAt >= fifteenMinsAgo &&
                    it.status != OrderStatus.PLACED &&
                    it.status != OrderStatus.CANCELLED
        }

        // Ngưỡng thực tế cho quán 20 bàn: >= 70% bàn (14/20 bàn) hoặc >= 7 đơn mới trong 15 phút
        val isHighTraffic = occupancyPercent >= 70 || recent15mCount >= 7
        // Ngưỡng đơn phức tạp: trung bình >= 25p/đơn VÀ tổng tồn đọng bếp >= 25 phút
        val isHighComplexity = avgMinutesPerOrder >= 25 && backlogMinutes >= 25

        val diagnosis = when {
            isHighTraffic && isHighComplexity -> BottleneckDiagnosis.CRITICAL_DUAL
            isHighComplexity -> BottleneckDiagnosis.HIGH_COMPLEXITY
            isHighTraffic || backlogMinutes >= 25 -> BottleneckDiagnosis.HIGH_TRAFFIC
            else -> BottleneckDiagnosis.NORMAL
        }

        return SystemLoadReport(
            timeProfile = profile,
            diagnosis = diagnosis,
            activeOrderCount = activeOrders.size,
            totalPendingDishes = totalDishes,
            estimatedBacklogMinutes = backlogMinutes,
            tableOccupancyPercent = occupancyPercent,
            avgMinutesPerOrder = avgMinutesPerOrder,
            recent15MinOrders = recent15mCount
        )
    }

    /**
     * 3. Gợi ý gom mẻ nấu cho Phòng bếp (Dish Batching)
     */
    fun extractBatchSuggestions(
        orders: List<Order>,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        readyItemKeys: Set<String> = emptySet()
    ): List<DishBatchSuggestion> {
        val activeOrders = orders.filter {
            it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
        }

        data class Accumulator(
            val displayName: String,
            var totalQty: Int = 0,
            val tables: MutableSet<String> = mutableSetOf(),
            val orderIds: MutableSet<String> = mutableSetOf(),
            var prepTime: Int = DEFAULT_DISH_PREP_MIN
        )

        val map = mutableMapOf<String, Accumulator>()

        activeOrders.forEach { order ->
            order.items.forEachIndexed { idx, item ->
                val itemKey = "${order.id}_$idx"
                if (!readyItemKeys.contains(itemKey)) {
                    val normKey = item.name.trim().lowercase()
                    val prep = menuPrepTimeMap[normKey] ?: DEFAULT_DISH_PREP_MIN
                    val acc = map.getOrPut(normKey) {
                        Accumulator(displayName = item.name.trim(), prepTime = prep)
                    }
                    acc.totalQty += item.quantity
                    acc.tables.add(order.tableNumber.ifBlank { "Bàn ?" })
                    acc.orderIds.add(order.id)
                }
            }
        }

        return map.values
            .filter { it.orderIds.size >= 2 && it.totalQty >= 2 }
            .map {
                DishBatchSuggestion(
                    dishName = it.displayName,
                    totalQuantity = it.totalQty,
                    orderCount = it.orderIds.size,
                    tableLabels = it.tables.toList(),
                    estimatedPrepMinutes = it.prepTime
                )
            }
            .sortedByDescending { it.totalQuantity }
    }

    /**
     * 4. Xây dựng hàng đợi thông minh cho Bếp:
     * - Chia đợt (Wave 1: First-Bite vs Wave 2: Món chính) cho đơn lớn
     * - Tính điểm ưu tiên động (Khai màn + Chống chờ lâu Aging + Đơn nhanh + Gom mẻ + Giải cứu SLA)
     */
    fun buildSmartKitchenQueue(
        orders: List<Order>,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        readyItemKeys: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis()
    ): List<KitchenWaveTask> {
        val profile = detectOperatingProfile(nowMillis)
        val batchNames = extractBatchSuggestions(orders, menuPrepTimeMap, readyItemKeys)
            .map { it.dishName.lowercase() }
            .toSet()

        val activeOrders = orders.filter {
            it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
        }

        val tasks = mutableListOf<KitchenWaveTask>()

        activeOrders.forEach { order ->
            val unservedItems = mutableListOf<Pair<Int, OrderItem>>()
            var alreadyReadyCount = 0

            order.items.forEachIndexed { idx, item ->
                val key = "${order.id}_$idx"
                if (readyItemKeys.contains(key)) {
                    alreadyReadyCount += item.quantity
                } else {
                    unservedItems.add(idx to item)
                }
            }

            if (unservedItems.isEmpty()) return@forEach

            val totalOrderQty = order.items.sumOf { it.quantity }
            val totalOrderPrep = estimateOrderRawPrepMinutes(order, menuPrepTimeMap)
            val waitMinutes = max(0, ((nowMillis - order.createdAt) / 60_000L).toInt())

            val expectedTotalMin = max(8, (totalOrderPrep * 1.15).roundToInt())
            val burnRate = waitMinutes.toDouble() / expectedTotalMin
            val slaLevel = when {
                burnRate > 1.0 -> SlaAlertLevel.OVERDUE
                burnRate >= 0.8 -> SlaAlertLevel.WARNING_80
                else -> SlaAlertLevel.ON_TRACK
            }

            val isLargeOrder = totalOrderQty >= LARGE_ORDER_ITEM_THRESHOLD ||
                    totalOrderPrep >= LARGE_ORDER_PREP_THRESHOLD

            if (isLargeOrder && unservedItems.size >= 2) {
                // Sắp xếp món theo thời gian nấu tăng dần để chọn món khai màn (First-Bite)
                val sortedByPrep = unservedItems.sortedBy { (_, item) ->
                    menuPrepTimeMap[item.name.trim().lowercase()] ?: DEFAULT_DISH_PREP_MIN
                }

                // Tách món nhanh nhất vào Đợt 1
                val wave1Items = sortedByPrep.take(1).map { it.second }
                val wave2Items = sortedByPrep.drop(1).map { it.second }

                tasks.add(
                    createWaveTask(
                        order = order,
                        waveNumber = 1,
                        waveTitle = if (alreadyReadyCount == 0) "Đợt 1: Lên món đầu" else "Đợt 1: Ra tiếp món nhanh",
                        items = wave1Items,
                        menuPrepTimeMap = menuPrepTimeMap,
                        hasZeroServedDishes = (alreadyReadyCount == 0),
                        waitMinutes = waitMinutes,
                        burnRate = burnRate,
                        slaLevel = slaLevel,
                        batchNames = batchNames,
                        profile = profile
                    )
                )

                if (wave2Items.isNotEmpty()) {
                    tasks.add(
                        createWaveTask(
                            order = order,
                            waveNumber = 2,
                            waveTitle = "Đợt 2: Món chính còn lại",
                            items = wave2Items,
                            menuPrepTimeMap = menuPrepTimeMap,
                            hasZeroServedDishes = false,
                            waitMinutes = waitMinutes,
                            burnRate = burnRate,
                            slaLevel = slaLevel,
                            batchNames = batchNames,
                            profile = profile
                        )
                    )
                }
            } else {
                // Đơn nhỏ / tiêu chuẩn -> giữ nguyên 1 đợt
                val title = if (totalOrderPrep <= 8) "Đơn nhanh" else "Đơn tiêu chuẩn"
                tasks.add(
                    createWaveTask(
                        order = order,
                        waveNumber = 1,
                        waveTitle = title,
                        items = unservedItems.map { it.second },
                        menuPrepTimeMap = menuPrepTimeMap,
                        hasZeroServedDishes = (alreadyReadyCount == 0),
                        waitMinutes = waitMinutes,
                        burnRate = burnRate,
                        slaLevel = slaLevel,
                        batchNames = batchNames,
                        profile = profile
                    )
                )
            }
        }

        // Sắp xếp giảm dần theo Điểm ưu tiên động
        return tasks.sortedWith(
            compareByDescending<KitchenWaveTask> { it.priorityScore }
                .thenByDescending { it.waitMinutes }
        )
    }

    private fun createWaveTask(
        order: Order,
        waveNumber: Int,
        waveTitle: String,
        items: List<OrderItem>,
        menuPrepTimeMap: Map<String, Int>,
        hasZeroServedDishes: Boolean,
        waitMinutes: Int,
        burnRate: Double,
        slaLevel: SlaAlertLevel,
        batchNames: Set<String>,
        profile: OperatingTimeProfile
    ): KitchenWaveTask {
        val badges = mutableListOf<String>()
        val wavePrep = estimateItemsPrepMinutes(items, menuPrepTimeMap)

        // Trọng số theo khung giờ
        val firstBiteWeight = if (profile == OperatingTimeProfile.DINNER_PEAK) 60 else 50
        val agingPerMin = if (profile == OperatingTimeProfile.DINNER_PEAK) 4 else 3
        val shortJobBonus = if (profile == OperatingTimeProfile.LUNCH_PEAK) 25 else 20
        val batchBonus = if (profile == OperatingTimeProfile.LUNCH_PEAK) 25 else 15

        var score = 0

        // 1. Điểm khai màn (First-Bite)
        if (hasZeroServedDishes && waveNumber == 1) {
            score += firstBiteWeight
            badges.add("Món đầu cho bàn")
        }

        // 2. Điểm chống chờ lâu (Aging)
        score += waitMinutes * agingPerMin

        // 3. Điểm giải phóng đơn nhanh
        if (wavePrep <= 8) {
            score += shortJobBonus
            if (!badges.contains("Món đầu cho bàn")) badges.add("Nấu nhanh")
        }

        // 4. Điểm gom mẻ trùng món
        val hasBatchableDish = items.any { batchNames.contains(it.name.trim().lowercase()) }
        if (hasBatchableDish) {
            score += batchBonus
            badges.add("Gom mẻ")
        }

        // 5. Điểm giải cứu SLA sắp trễ / quá hạn
        when (slaLevel) {
            SlaAlertLevel.OVERDUE -> {
                score += 65
                badges.add("Quá hạn SLA")
            }
            SlaAlertLevel.WARNING_80 -> {
                score += 40
                badges.add("Sắp tới hẹn")
            }
            SlaAlertLevel.ON_TRACK -> Unit
        }

        // Đang nấu (PREPARING) được ưu tiên hoàn tất dứt điểm
        if (order.status == OrderStatus.PREPARING && waveNumber == 1) {
            score += 15
        }

        return KitchenWaveTask(
            taskId = "${order.id}_w$waveNumber",
            orderId = order.id,
            tableNumber = order.tableNumber,
            waveNumber = waveNumber,
            waveTitle = waveTitle,
            items = items,
            estimatedPrepMinutes = wavePrep,
            priorityScore = score,
            waitMinutes = waitMinutes,
            burnRate = burnRate,
            slaLevel = slaLevel,
            reasonBadges = badges
        )
    }

    /**
     * 5. Tính ETA động & Trạng thái SLA cho từng đơn hàng (Hiển thị phía Khách hàng)
     */
    fun calculateCustomerOrderEta(
        targetOrder: Order,
        allOrders: List<Order>,
        occupiedTablesCount: Int = 0,
        totalTablesCount: Int = 20,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        kitchenStations: Int = 2,
        nowMillis: Long = System.currentTimeMillis()
    ): CustomerOrderEtaInfo {
        val startOfDay = getStartOfDayMillis(nowMillis)
        val loadReport = diagnoseSystemLoad(
            orders = allOrders,
            occupiedTablesCount = occupiedTablesCount,
            totalTablesCount = totalTablesCount,
            menuPrepTimeMap = menuPrepTimeMap,
            kitchenStations = kitchenStations,
            nowMillis = nowMillis
        )

        val ownPrep = estimateOrderRawPrepMinutes(targetOrder, menuPrepTimeMap)
        val elapsedMinutes = max(0, ((nowMillis - targetOrder.createdAt) / 60_000L).toInt())

        if (targetOrder.status == OrderStatus.READY || targetOrder.status == OrderStatus.COMPLETED) {
            return CustomerOrderEtaInfo(
                orderId = targetOrder.id,
                estimatedRemainingMinutes = 0,
                initialExpectedMinutes = ownPrep,
                elapsedMinutes = elapsedMinutes,
                burnRate = 0.0,
                slaLevel = SlaAlertLevel.ON_TRACK,
                statusMessage = "Món ăn của bạn đã sẵn sàng!",
                isPeakHour = loadReport.diagnosis != BottleneckDiagnosis.NORMAL
            )
        }

        // Tổng thời gian các đơn trong ngày đặt trước đang chờ xử lý
        val aheadOrders = allOrders.filter {
            it.id != targetOrder.id &&
                    it.createdAt >= startOfDay &&
                    (it.status == OrderStatus.PLACED || it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING) &&
                    it.createdAt < targetOrder.createdAt
        }
        val aheadWorkMinutes = aheadOrders.sumOf { estimateOrderRawPrepMinutes(it, menuPrepTimeMap) }
        val safeStations = max(1, kitchenStations)
        val queueDelay = (aheadWorkMinutes.toDouble() / safeStations) * loadReport.diagnosis.rushMultiplier

        val initialExpected = max(5, ceil(queueDelay + ownPrep).toInt())
        val burnRate = elapsedMinutes.toDouble() / initialExpected

        val slaLevel = when {
            burnRate > 1.0 -> SlaAlertLevel.OVERDUE
            burnRate >= 0.8 -> SlaAlertLevel.WARNING_80
            else -> SlaAlertLevel.ON_TRACK
        }

        // Không bao giờ để đồng hồ đứng yên ở 0 phút khi món chưa xong
        val remainingMinutes = when {
            slaLevel == SlaAlertLevel.OVERDUE -> max(3, ceil(ownPrep * 0.35).toInt())
            else -> max(2, initialExpected - elapsedMinutes)
        }

        val statusMessage = when (slaLevel) {
            SlaAlertLevel.OVERDUE ->
                "Bếp đang ưu tiên hoàn tất khâu cuối cho bàn bạn (dự kiến thêm ~$remainingMinutes phút)."
            SlaAlertLevel.WARNING_80 ->
                "Món ăn của bạn đang được đẩy lên đầu hàng đợi, dự kiến xong trong ~$remainingMinutes phút."
            SlaAlertLevel.ON_TRACK ->
                if (loadReport.diagnosis != BottleneckDiagnosis.NORMAL) {
                    "Nhà hàng đang trong khung giờ cao điểm — Dự kiến hoàn thành sau ~$remainingMinutes phút."
                } else {
                    "Đơn hàng đang được chế biến đúng tiến độ (~$remainingMinutes phút nữa)."
                }
        }

        return CustomerOrderEtaInfo(
            orderId = targetOrder.id,
            estimatedRemainingMinutes = remainingMinutes,
            initialExpectedMinutes = initialExpected,
            elapsedMinutes = elapsedMinutes,
            burnRate = burnRate,
            slaLevel = slaLevel,
            statusMessage = statusMessage,
            isPeakHour = loadReport.diagnosis != BottleneckDiagnosis.NORMAL
        )
    }

    /**
     * 6. Phân tích biểu đồ lưu lượng theo khung giờ TRONG NGÀY (09:00 - 22:00) cho Manager
     * Ngưỡng cao điểm thực tế (20 bàn): >= 8 đơn/giờ hoặc >= 40 món/giờ
     */
    fun analyzeHourlyTraffic(
        orders: List<Order>,
        targetDateMillis: Long = System.currentTimeMillis()
    ): List<HourlyTrafficStat> {
        val startOfDay = getStartOfDayMillis(targetDateMillis)
        val endOfDay = startOfDay + 24 * 60 * 60_000L

        val dailyValidOrders = orders.filter {
            it.status != OrderStatus.CANCELLED &&
                    it.createdAt in startOfDay until endOfDay
        }

        val cal = Calendar.getInstance()
        val hourlyCounts = IntArray(24)
        val hourlyDishes = IntArray(24)

        dailyValidOrders.forEach { order ->
            cal.timeInMillis = order.createdAt
            val h = cal.get(Calendar.HOUR_OF_DAY)
            if (h in 0..23) {
                hourlyCounts[h]++
                hourlyDishes[h] += order.items.sumOf { it.quantity }
            }
        }

        // Xét khung giờ hoạt động từ 09:00 đến 21:59 (9..21)
        val activeHours = (9..21).toList()
        val values = activeHours.map { hourlyCounts[it].toDouble() }
        val mean = if (values.isNotEmpty()) values.average() else 0.0
        val variance = if (values.isNotEmpty()) {
            values.map { (it - mean) * (it - mean) }.average()
        } else 0.0
        val stdDev = sqrt(variance)
        val dynamicThreshold = mean + stdDev

        // Mốc sàn tối thiểu để đạt trạng thái giờ cao điểm thực tế
        val minPeakOrders = 8
        val minPeakDishes = 40

        return activeHours.map { hour ->
            val count = hourlyCounts[hour]
            val dishes = hourlyDishes[hour]
            val meetsVolumeFloor = count >= minPeakOrders || dishes >= minPeakDishes
            val isStatisticalPeak = count >= dynamicThreshold
            val isScheduledRushWindow = (hour == 11 || hour in 18..19)

            HourlyTrafficStat(
                hour = hour,
                label = String.format("%02d:00", hour),
                orderCount = count,
                dishCount = dishes,
                isPeakHour = meetsVolumeFloor && (isStatisticalPeak || isScheduledRushWindow)
            )
        }
    }

    /**
     * Ước tính tổng thời gian nấu thô của 1 đơn hàng (có tính yếu tố nấu song song nhẹ khi > 1 món)
     */
    fun estimateOrderRawPrepMinutes(
        order: Order,
        menuPrepTimeMap: Map<String, Int> = emptyMap()
    ): Int = estimateItemsPrepMinutes(order.items, menuPrepTimeMap)

    fun estimateItemsPrepMinutes(
        items: List<OrderItem>,
        menuPrepTimeMap: Map<String, Int> = emptyMap()
    ): Int {
        if (items.isEmpty()) return 5
        var sumMinutes = 0
        var maxSingleDish = 0
        items.forEach { item ->
            val unitPrep = menuPrepTimeMap[item.name.trim().lowercase()] ?: DEFAULT_DISH_PREP_MIN
            // Mỗi phần thêm cùng 1 món chỉ tốn thêm 35% thời gian nhờ nấu chung mẻ
            val itemTotal = unitPrep + ((item.quantity - 1) * unitPrep * 0.35).roundToInt()
            sumMinutes += itemTotal
            if (unitPrep > maxSingleDish) maxSingleDish = unitPrep
        }
        // Kết hợp thời gian món lâu nhất + 55% tổng các món phụ
        return max(maxSingleDish, (maxSingleDish + (sumMinutes - maxSingleDish) * 0.55).roundToInt())
    }
}