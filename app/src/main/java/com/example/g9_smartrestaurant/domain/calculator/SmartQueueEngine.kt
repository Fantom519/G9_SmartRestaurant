package com.example.g9_smartrestaurant.domain.calculator

import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hồ sơ vận hành theo khung giờ kinh doanh (08:00 - 22:00)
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

data class BatchNoteDetail(
    val tableLabel: String,
    val quantity: Int,
    val note: String
)

data class DishBatchSuggestion(
    val dishName: String,
    val totalQuantity: Int,
    val orderCount: Int,
    val tableLabels: List<String>,
    val estimatedPrepMinutes: Int,
    val standardQuantity: Int = totalQuantity,
    val specialNotes: List<BatchNoteDetail> = emptyList(),
    val hasSpecialNotes: Boolean = false,
    val canBatchCookSafely: Boolean = true,
    val normalizedNoteKey: String = ""
)

data class ReverseBatchCandidate(
    val dishName: String,
    val activeQuantity: Int,
    val activeOrderCount: Int,
    val estimatedPrepMinutes: Int,
    val estimatedMinutesSaved: Int,
    val tableLabels: List<String>
)

data class KitchenConciergeContext(
    val loadReport: SystemLoadReport,
    val reverseBatchCandidates: List<ReverseBatchCandidate>,
    val fastDishMaxPrepMinutes: Int,
    val shouldPromoteFastDishes: Boolean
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
    val reasonBadges: List<String>,
    val itemKeys: List<String> = emptyList(),
    val hasSpecialNotes: Boolean = false,
    val specialNoteSummaries: List<String> = emptyList()
)

data class CustomerOrderEtaInfo(
    val orderId: String,
    val estimatedRemainingMinutes: Int,
    val initialExpectedMinutes: Int,
    val elapsedMinutes: Int,
    val burnRate: Double,
    val slaLevel: SlaAlertLevel,
    val statusMessage: String,
    val isPeakHour: Boolean,
    val remainingDishCount: Int = 0,
    val queuePosition: Int = 0
)

data class HourlyTrafficStat(
    val hour: Int,                 // 8..21 (tương ứng 08:00 - 22:00)
    val label: String,             // "08:00" .. "21:00"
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

    private fun normalizeNote(note: String): String {
        return note.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    }

    private fun lookupPrepTime(dishName: String, menuPrepTimeMap: Map<String, Int>): Int {
        val trimmed = dishName.trim()
        return menuPrepTimeMap[trimmed.lowercase(Locale.ROOT)]
            ?: menuPrepTimeMap[trimmed]
            ?: DEFAULT_DISH_PREP_MIN
    }

    private fun tableSortKey(label: String): Int {
        return label.filter { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE
    }

    private fun getUnservedIndexedItems(
        order: Order,
        externalReadyKeys: Set<String>
    ): List<Pair<Int, OrderItem>> {
        val combinedReadyKeys = order.readyItemKeys.toSet() + externalReadyKeys
        return order.items.mapIndexedNotNull { idx, item ->
            val key = "${order.id}_$idx"
            if (combinedReadyKeys.contains(key)) null else idx to item
        }
    }

    private fun calculateMeanPlusStdDev(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val mean = values.average()
        val variance = values.map { (it - mean) * (it - mean) }.average()
        return mean + sqrt(variance)
    }

    /**
     * 1. Xác định hồ sơ khung giờ hiện tại (08:00 - 22:00)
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
     * Chỉ tính trên các món chưa đánh dấu hoàn thành (readyItemKeys).
     */
    fun diagnoseSystemLoad(
        orders: List<Order>,
        occupiedTablesCount: Int,
        totalTablesCount: Int = 20,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        kitchenStations: Int = 2,
        nowMillis: Long = System.currentTimeMillis(),
        readyItemKeys: Set<String> = emptySet()
    ): SystemLoadReport {
        val profile = detectOperatingProfile(nowMillis)
        val startOfDay = getStartOfDayMillis(nowMillis)

        // Chỉ tính các đơn ĐÃ XÁC NHẬN chuyển xuống bếp trong ngày hôm nay
        val todayOrders = orders.filter { it.createdAt >= startOfDay }
        val activeOrders = todayOrders.filter {
            it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
        }

        val pendingByOrder = activeOrders.mapNotNull { order ->
            val unservedItems = getUnservedIndexedItems(order, readyItemKeys).map { it.second }
            if (unservedItems.isEmpty()) null else order to unservedItems
        }

        val totalDishes = pendingByOrder.sumOf { (_, items) -> items.sumOf { it.quantity } }
        val totalWorkMinutes = pendingByOrder.sumOf { (_, items) ->
            estimateItemsPrepMinutes(items, menuPrepTimeMap)
        }

        val safeStations = max(1, kitchenStations)
        val backlogMinutes = ceil(totalWorkMinutes.toDouble() / safeStations).toInt()
        val avgMinutesPerOrder = if (pendingByOrder.isNotEmpty()) {
            (totalWorkMinutes.toDouble() / pendingByOrder.size).roundToInt()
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
            activeOrderCount = pendingByOrder.size,
            totalPendingDishes = totalDishes,
            estimatedBacklogMinutes = backlogMinutes,
            tableOccupancyPercent = occupancyPercent,
            avgMinutesPerOrder = avgMinutesPerOrder,
            recent15MinOrders = recent15mCount
        )
    }

    /**
     * 3. Gợi ý gom mẻ nấu cho Phòng bếp (Dish Batching) có tách & cảnh báo ghi chú đặc biệt.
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
            var standardQty: Int = 0,
            val tables: MutableSet<String> = mutableSetOf(),
            val orderIds: MutableSet<String> = mutableSetOf(),
            val normalizedNotes: MutableSet<String> = mutableSetOf(),
            val specialNoteDetails: MutableList<BatchNoteDetail> = mutableListOf(),
            var prepTime: Int = DEFAULT_DISH_PREP_MIN
        )

        val map = mutableMapOf<String, Accumulator>()

        activeOrders.forEach { order ->
            val tableLabel = order.tableNumber.ifBlank { "Bàn ?" }
            val unservedItems = getUnservedIndexedItems(order, readyItemKeys)

            unservedItems.forEach { (_, item) ->
                val normName = item.name.trim().lowercase(Locale.ROOT)
                val prep = lookupPrepTime(item.name, menuPrepTimeMap)
                val rawNote = item.notes.trim()
                val normNote = normalizeNote(rawNote)

                val acc = map.getOrPut(normName) {
                    Accumulator(displayName = item.name.trim(), prepTime = prep)
                }
                acc.totalQty += item.quantity
                acc.tables.add(tableLabel)
                acc.orderIds.add(order.id)
                acc.normalizedNotes.add(normNote)

                if (normNote.isEmpty()) {
                    acc.standardQty += item.quantity
                } else {
                    acc.specialNoteDetails.add(
                        BatchNoteDetail(
                            tableLabel = tableLabel,
                            quantity = item.quantity,
                            note = rawNote
                        )
                    )
                }
            }
        }

        return map.values
            .filter { it.orderIds.size >= 2 && it.totalQty >= 2 }
            .map { acc ->
                val hasSpecial = acc.specialNoteDetails.isNotEmpty()
                // An toàn để nấu chung 1 mẻ khi mọi phần đều không có ghi chú hoặc cùng 1 ghi chú giống hệt
                val canCookSafely = acc.normalizedNotes.size <= 1
                val sharedNoteKey = if (canCookSafely) acc.normalizedNotes.firstOrNull().orEmpty() else ""

                DishBatchSuggestion(
                    dishName = acc.displayName,
                    totalQuantity = acc.totalQty,
                    orderCount = acc.orderIds.size,
                    tableLabels = acc.tables.sortedBy { tableSortKey(it) },
                    estimatedPrepMinutes = acc.prepTime,
                    standardQuantity = acc.standardQty,
                    specialNotes = acc.specialNoteDetails,
                    hasSpecialNotes = hasSpecial,
                    canBatchCookSafely = canCookSafely,
                    normalizedNoteKey = sharedNoteKey
                )
            }
            .sortedWith(
                compareByDescending<DishBatchSuggestion> { it.canBatchCookSafely }
                    .thenByDescending { it.totalQuantity }
            )
    }

    /**
     * 3b. Dữ liệu Gom mẻ ngược (Reverse Batching) cho AI Concierge:
     * Lấy các món chuẩn (không ghi chú riêng) đang có ở bếp (kể cả mới 1 đơn) để gợi ý khách đặt theo.
     */
    fun extractReverseBatchCandidates(
        orders: List<Order>,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        readyItemKeys: Set<String> = emptySet(),
        limit: Int = 5
    ): List<ReverseBatchCandidate> {
        val activeOrders = orders.filter {
            it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
        }

        data class CandidateAcc(
            val displayName: String,
            var qty: Int = 0,
            val orderIds: MutableSet<String> = mutableSetOf(),
            val tables: MutableSet<String> = mutableSetOf(),
            val prepTime: Int
        )

        val map = mutableMapOf<String, CandidateAcc>()

        activeOrders.forEach { order ->
            val tableLabel = order.tableNumber.ifBlank { "Bàn ?" }
            getUnservedIndexedItems(order, readyItemKeys).forEach { (_, item) ->
                if (normalizeNote(item.notes).isNotEmpty()) return@forEach

                val normName = item.name.trim().lowercase(Locale.ROOT)
                val prep = lookupPrepTime(item.name, menuPrepTimeMap)
                val acc = map.getOrPut(normName) {
                    CandidateAcc(displayName = item.name.trim(), prepTime = prep)
                }
                acc.qty += item.quantity
                acc.orderIds.add(order.id)
                acc.tables.add(tableLabel)
            }
        }

        return map.values
            .map { acc ->
                val saved = if (acc.prepTime <= 2) {
                    1
                } else {
                    (acc.prepTime * 0.45).roundToInt().coerceIn(1, acc.prepTime - 1)
                }
                ReverseBatchCandidate(
                    dishName = acc.displayName,
                    activeQuantity = acc.qty,
                    activeOrderCount = acc.orderIds.size,
                    estimatedPrepMinutes = acc.prepTime,
                    estimatedMinutesSaved = saved,
                    tableLabels = acc.tables.sortedBy { tableSortKey(it) }
                )
            }
            .sortedWith(
                compareByDescending<ReverseBatchCandidate> { it.activeOrderCount }
                    .thenByDescending { it.activeQuantity }
                    .thenByDescending { it.estimatedMinutesSaved }
            )
            .take(max(1, limit))
    }

    /**
     * 3c. Đóng gói ngữ cảnh tải bếp theo thời gian thực để cung cấp cho AI Concierge (Chặng 3).
     */
    fun buildConciergeContext(
        orders: List<Order>,
        occupiedTablesCount: Int,
        totalTablesCount: Int = 20,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        kitchenStations: Int = 2,
        nowMillis: Long = System.currentTimeMillis(),
        readyItemKeys: Set<String> = emptySet()
    ): KitchenConciergeContext {
        val loadReport = diagnoseSystemLoad(
            orders = orders,
            occupiedTablesCount = occupiedTablesCount,
            totalTablesCount = totalTablesCount,
            menuPrepTimeMap = menuPrepTimeMap,
            kitchenStations = kitchenStations,
            nowMillis = nowMillis,
            readyItemKeys = readyItemKeys
        )
        val fastThreshold = when (loadReport.diagnosis) {
            BottleneckDiagnosis.CRITICAL_DUAL -> 8
            BottleneckDiagnosis.HIGH_COMPLEXITY -> 10
            BottleneckDiagnosis.HIGH_TRAFFIC -> 12
            BottleneckDiagnosis.NORMAL -> 15
        }
        return KitchenConciergeContext(
            loadReport = loadReport,
            reverseBatchCandidates = extractReverseBatchCandidates(orders, menuPrepTimeMap, readyItemKeys),
            fastDishMaxPrepMinutes = fastThreshold,
            shouldPromoteFastDishes = loadReport.diagnosis != BottleneckDiagnosis.NORMAL ||
                    loadReport.estimatedBacklogMinutes >= 20
        )
    }

    /**
     * 4. Xây dựng hàng đợi thông minh cho Bếp:
     * - Chia đợt (Wave 1: First-Bite vs Wave 2: Món chính) cho đơn lớn
     * - Tính điểm ưu tiên động (Khai màn + Aging + Đơn nhanh + Gom mẻ + Giải cứu SLA)
     * - SLA tính từ confirmedAt (fallback createdAt với đơn cũ)
     */
    fun buildSmartKitchenQueue(
        orders: List<Order>,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        readyItemKeys: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis()
    ): List<KitchenWaveTask> {
        val profile = detectOperatingProfile(nowMillis)
        val batchMap = extractBatchSuggestions(orders, menuPrepTimeMap, readyItemKeys)
            .associateBy { it.dishName.trim().lowercase(Locale.ROOT) }

        val activeOrders = orders.filter {
            it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
        }

        val tasks = mutableListOf<KitchenWaveTask>()

        activeOrders.forEach { order ->
            val unservedItems = getUnservedIndexedItems(order, readyItemKeys)
            if (unservedItems.isEmpty()) return@forEach

            val totalOrderQty = order.items.sumOf { it.quantity }
            val unservedQty = unservedItems.sumOf { it.second.quantity }
            val alreadyReadyCount = max(0, totalOrderQty - unservedQty)

            val totalOrderPrep = estimateOrderRawPrepMinutes(order, menuPrepTimeMap)
            val kitchenStartMillis = order.confirmedAt.takeIf { it > 0L } ?: order.createdAt
            val waitMinutes = max(0, ((nowMillis - kitchenStartMillis) / 60_000L).toInt())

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
                    lookupPrepTime(item.name, menuPrepTimeMap)
                }

                val wave1Indexed = sortedByPrep.take(1)
                val wave2Indexed = sortedByPrep.drop(1)

                tasks.add(
                    createWaveTask(
                        order = order,
                        waveNumber = 1,
                        waveTitle = if (alreadyReadyCount == 0) "Đợt 1: Lên món đầu" else "Đợt 1: Ra tiếp món nhanh",
                        indexedItems = wave1Indexed,
                        menuPrepTimeMap = menuPrepTimeMap,
                        hasZeroServedDishes = (alreadyReadyCount == 0),
                        waitMinutes = waitMinutes,
                        burnRate = burnRate,
                        slaLevel = slaLevel,
                        batchMap = batchMap,
                        profile = profile
                    )
                )

                if (wave2Indexed.isNotEmpty()) {
                    tasks.add(
                        createWaveTask(
                            order = order,
                            waveNumber = 2,
                            waveTitle = "Đợt 2: Món chính còn lại",
                            indexedItems = wave2Indexed,
                            menuPrepTimeMap = menuPrepTimeMap,
                            hasZeroServedDishes = false,
                            waitMinutes = waitMinutes,
                            burnRate = burnRate,
                            slaLevel = slaLevel,
                            batchMap = batchMap,
                            profile = profile
                        )
                    )
                }
            } else {
                val title = if (totalOrderPrep <= 8) "Đơn nhanh" else "Đơn tiêu chuẩn"
                tasks.add(
                    createWaveTask(
                        order = order,
                        waveNumber = 1,
                        waveTitle = title,
                        indexedItems = unservedItems,
                        menuPrepTimeMap = menuPrepTimeMap,
                        hasZeroServedDishes = (alreadyReadyCount == 0),
                        waitMinutes = waitMinutes,
                        burnRate = burnRate,
                        slaLevel = slaLevel,
                        batchMap = batchMap,
                        profile = profile
                    )
                )
            }
        }

        return tasks.sortedWith(
            compareByDescending<KitchenWaveTask> { it.priorityScore }
                .thenByDescending { it.waitMinutes }
        )
    }

    private fun createWaveTask(
        order: Order,
        waveNumber: Int,
        waveTitle: String,
        indexedItems: List<Pair<Int, OrderItem>>,
        menuPrepTimeMap: Map<String, Int>,
        hasZeroServedDishes: Boolean,
        waitMinutes: Int,
        burnRate: Double,
        slaLevel: SlaAlertLevel,
        batchMap: Map<String, DishBatchSuggestion>,
        profile: OperatingTimeProfile
    ): KitchenWaveTask {
        val items = indexedItems.map { it.second }
        val itemKeys = indexedItems.map { "${order.id}_${it.first}" }
        val badges = mutableListOf<String>()
        val wavePrep = estimateItemsPrepMinutes(items, menuPrepTimeMap)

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

        // 4. Điểm gom mẻ trùng món (kèm phân biệt ghi chú riêng)
        val matchingBatches = items.mapNotNull { batchMap[it.name.trim().lowercase(Locale.ROOT)] }
        if (matchingBatches.isNotEmpty()) {
            score += batchBonus
            if (matchingBatches.any { !it.canBatchCookSafely }) {
                badges.add("Gom mẻ (lưu ý ghi chú)")
            } else {
                badges.add("Gom mẻ")
            }
        }

        // 4b. Cảnh báo món có ghi chú đặc biệt
        val specialNoteSummaries = items.mapNotNull { item ->
            val note = item.notes.trim()
            if (note.isNotEmpty()) "${item.name.trim()}: $note" else null
        }
        if (specialNoteSummaries.isNotEmpty()) {
            badges.add("Có ghi chú riêng")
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
            reasonBadges = badges,
            itemKeys = itemKeys,
            hasSpecialNotes = specialNoteSummaries.isNotEmpty(),
            specialNoteSummaries = specialNoteSummaries
        )
    }

    /**
     * 5. Tính ETA động & Trạng thái SLA cho từng đơn hàng (Hiển thị phía Khách hàng)
     * - Tính tải thực còn lại của cả đơn xếp trước lẫn chính đơn hiện tại dựa trên readyItemKeys.
     * - Hỗ trợ đầy đủ trạng thái SERVED / COMPLETED / CANCELLED.
     */
    fun calculateCustomerOrderEta(
        targetOrder: Order,
        allOrders: List<Order>,
        occupiedTablesCount: Int = 0,
        totalTablesCount: Int = 20,
        menuPrepTimeMap: Map<String, Int> = emptyMap(),
        kitchenStations: Int = 2,
        nowMillis: Long = System.currentTimeMillis(),
        readyItemKeys: Set<String> = emptySet()
    ): CustomerOrderEtaInfo {
        val startOfDay = getStartOfDayMillis(nowMillis)
        val loadReport = diagnoseSystemLoad(
            orders = allOrders,
            occupiedTablesCount = occupiedTablesCount,
            totalTablesCount = totalTablesCount,
            menuPrepTimeMap = menuPrepTimeMap,
            kitchenStations = kitchenStations,
            nowMillis = nowMillis,
            readyItemKeys = readyItemKeys
        )

        val ownPrep = estimateOrderRawPrepMinutes(targetOrder, menuPrepTimeMap)
        val elapsedMinutes = max(0, ((nowMillis - targetOrder.createdAt) / 60_000L).toInt())
        val isPeakNow = loadReport.diagnosis != BottleneckDiagnosis.NORMAL

        when (targetOrder.status) {
            OrderStatus.READY -> return CustomerOrderEtaInfo(
                orderId = targetOrder.id,
                estimatedRemainingMinutes = 0,
                initialExpectedMinutes = ownPrep,
                elapsedMinutes = elapsedMinutes,
                burnRate = 0.0,
                slaLevel = SlaAlertLevel.ON_TRACK,
                statusMessage = "Món ăn của bạn đã sẵn sàng!",
                isPeakHour = isPeakNow,
                remainingDishCount = 0,
                queuePosition = 0
            )

            OrderStatus.SERVED -> return CustomerOrderEtaInfo(
                orderId = targetOrder.id,
                estimatedRemainingMinutes = 0,
                initialExpectedMinutes = ownPrep,
                elapsedMinutes = elapsedMinutes,
                burnRate = 0.0,
                slaLevel = SlaAlertLevel.ON_TRACK,
                statusMessage = "Món ăn đã được phục vụ — chúc bạn ngon miệng!",
                isPeakHour = isPeakNow,
                remainingDishCount = 0,
                queuePosition = 0
            )

            OrderStatus.COMPLETED -> return CustomerOrderEtaInfo(
                orderId = targetOrder.id,
                estimatedRemainingMinutes = 0,
                initialExpectedMinutes = ownPrep,
                elapsedMinutes = elapsedMinutes,
                burnRate = 0.0,
                slaLevel = SlaAlertLevel.ON_TRACK,
                statusMessage = "Đơn hàng đã thanh toán hoàn tất. Cảm ơn bạn!",
                isPeakHour = isPeakNow,
                remainingDishCount = 0,
                queuePosition = 0
            )

            OrderStatus.CANCELLED -> return CustomerOrderEtaInfo(
                orderId = targetOrder.id,
                estimatedRemainingMinutes = 0,
                initialExpectedMinutes = ownPrep,
                elapsedMinutes = elapsedMinutes,
                burnRate = 0.0,
                slaLevel = SlaAlertLevel.ON_TRACK,
                statusMessage = "Đơn hàng đã bị hủy.",
                isPeakHour = isPeakNow,
                remainingDishCount = 0,
                queuePosition = 0
            )

            else -> Unit
        }

        // Chỉ tính thời gian còn lại của các món chưa xong trong các đơn xếp trước
        val aheadOrders = allOrders.filter {
            it.id != targetOrder.id &&
                    it.createdAt >= startOfDay &&
                    (it.status == OrderStatus.PLACED ||
                            it.status == OrderStatus.CONFIRMED ||
                            it.status == OrderStatus.PREPARING) &&
                    (it.createdAt < targetOrder.createdAt ||
                            (it.createdAt == targetOrder.createdAt && it.id < targetOrder.id))
        }
        val aheadWorkMinutes = aheadOrders.sumOf { order ->
            val unservedAhead = getUnservedIndexedItems(order, readyItemKeys).map { it.second }
            if (unservedAhead.isEmpty()) 0 else estimateItemsPrepMinutes(unservedAhead, menuPrepTimeMap)
        }

        val unservedTarget = getUnservedIndexedItems(targetOrder, readyItemKeys).map { it.second }
        val remainingDishCount = unservedTarget.sumOf { it.quantity }
        val remainingOwnPrep = if (unservedTarget.isEmpty()) 0 else estimateItemsPrepMinutes(unservedTarget, menuPrepTimeMap)

        val safeStations = max(1, kitchenStations)
        val queueDelay = (aheadWorkMinutes.toDouble() / safeStations) * loadReport.diagnosis.rushMultiplier

        val initialExpected = max(5, ceil(queueDelay + ownPrep).toInt())
        val burnRate = elapsedMinutes.toDouble() / initialExpected

        val slaLevel = when {
            burnRate > 1.0 -> SlaAlertLevel.OVERDUE
            burnRate >= 0.8 -> SlaAlertLevel.WARNING_80
            else -> SlaAlertLevel.ON_TRACK
        }

        // Giảm ngay ETA nếu món nặng đã xong hoặc các đơn phía trước đã hoàn tất
        val remainingMinutes = when {
            unservedTarget.isEmpty() -> 1
            slaLevel == SlaAlertLevel.OVERDUE -> max(3, ceil(remainingOwnPrep * 0.35).toInt())
            else -> min(
                max(2, initialExpected - elapsedMinutes),
                max(2, ceil(queueDelay + remainingOwnPrep).toInt())
            )
        }

        val statusMessage = when {
            unservedTarget.isEmpty() ->
                "Bếp đang kiểm tra và chuyển món ra bàn bạn (~1 phút nữa)."
            slaLevel == SlaAlertLevel.OVERDUE ->
                "Bếp đang ưu tiên hoàn tất khâu cuối cho bàn bạn (dự kiến thêm ~$remainingMinutes phút)."
            slaLevel == SlaAlertLevel.WARNING_80 ->
                "Món ăn của bạn đang được đẩy lên đầu hàng đợi, dự kiến xong trong ~$remainingMinutes phút."
            isPeakNow ->
                "Nhà hàng đang trong khung giờ cao điểm — dự kiến hoàn thành sau ~$remainingMinutes phút."
            else ->
                "Đơn hàng đang được chế biến đúng tiến độ (~$remainingMinutes phút nữa)."
        }

        return CustomerOrderEtaInfo(
            orderId = targetOrder.id,
            estimatedRemainingMinutes = remainingMinutes,
            initialExpectedMinutes = initialExpected,
            elapsedMinutes = elapsedMinutes,
            burnRate = burnRate,
            slaLevel = slaLevel,
            statusMessage = statusMessage,
            isPeakHour = isPeakNow,
            remainingDishCount = remainingDishCount,
            queuePosition = aheadOrders.size + 1
        )
    }

    /**
     * 6. Phân tích biểu đồ lưu lượng theo khung giờ TRONG NGÀY (08:00 - 22:00) cho Manager.
     * Ngưỡng cao điểm thực tế (20 bàn): >= 8 đơn/giờ hoặc >= 40 món/giờ.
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

        // 08:00 đến 21:59 (hiển thị 14 cột: 08:00-09:00 ... 21:00-22:00)
        val activeHours = (8..21).toList()
        val orderDynamicThreshold = calculateMeanPlusStdDev(activeHours.map { hourlyCounts[it].toDouble() })
        val dishDynamicThreshold = calculateMeanPlusStdDev(activeHours.map { hourlyDishes[it].toDouble() })

        val minPeakOrders = 8
        val minPeakDishes = 40

        return activeHours.map { hour ->
            val count = hourlyCounts[hour]
            val dishes = hourlyDishes[hour]
            val meetsVolumeFloor = count >= minPeakOrders || dishes >= minPeakDishes
            val isStatisticalPeak = count >= orderDynamicThreshold || dishes >= dishDynamicThreshold
            val isScheduledRushWindow = (hour == 11 || hour in 18..19)

            HourlyTrafficStat(
                hour = hour,
                label = String.format(Locale.US, "%02d:00", hour),
                orderCount = count,
                dishCount = dishes,
                isPeakHour = meetsVolumeFloor && (isStatisticalPeak || isScheduledRushWindow)
            )
        }
    }

    /**
     * Ước tính tổng thời gian nấu thô của 1 đơn hàng (có tính nấu song song nhẹ khi > 1 món)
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
            val unitPrep = lookupPrepTime(item.name, menuPrepTimeMap)
            // Mỗi phần thêm cùng 1 món chỉ tốn thêm 35% thời gian nhờ nấu chung mẻ
            val itemTotal = unitPrep + ((item.quantity - 1) * unitPrep * 0.35).roundToInt()
            sumMinutes += itemTotal
            if (unitPrep > maxSingleDish) maxSingleDish = unitPrep
        }
        // Kết hợp thời gian món lâu nhất + 55% tổng các món phụ
        return max(maxSingleDish, (maxSingleDish + (sumMinutes - maxSingleDish) * 0.55).roundToInt())
    }
}