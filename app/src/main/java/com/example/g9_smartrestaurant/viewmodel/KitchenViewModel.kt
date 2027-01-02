package com.example.g9_smartrestaurant.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.g9_smartrestaurant.domain.calculator.BottleneckDiagnosis
import com.example.g9_smartrestaurant.domain.calculator.DishBatchSuggestion
import com.example.g9_smartrestaurant.domain.calculator.KitchenWaveTask
import com.example.g9_smartrestaurant.domain.calculator.OperatingTimeProfile
import com.example.g9_smartrestaurant.domain.calculator.SmartQueueEngine
import com.example.g9_smartrestaurant.domain.calculator.SystemLoadReport
import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import com.example.g9_smartrestaurant.repository.OrderRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

class KitchenViewModel(
    private val repository: OrderRepository = OrderRepository()
) : ViewModel() {

    private fun getStartOfToday(): Long {
        return Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    // Nhịp cập nhật mỗi 15 giây để điểm Aging & SLA BurnRate tự động tăng theo thời gian chờ
    private val tickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(15_000L)
        }
    }

    private val menuPrepTimes = repository.observeMenuPrepTimes()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyMap<String, Int>()
        )

    // 1. Danh sách đơn hàng active của HÔM NAY
    val orders: StateFlow<List<Order>> = repository.observeActiveOrders()
        .map { orderList ->
            val startOfToday = getStartOfToday()
            orderList.filter { order -> order.createdAt >= startOfToday }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // 2. Danh sách đơn hàng LỊCH SỬ (các ngày trước)
    val historyOrders: StateFlow<List<Order>> = repository.observeActiveOrders()
        .map { orderList ->
            val startOfToday = getStartOfToday()
            orderList.filter { order -> order.createdAt < startOfToday }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // 3. Hàng đợi thông minh đã chia đợt (Wave 1: Món đầu / Wave 2: Món chính) & xếp điểm ưu tiên
    val smartQueueTasks: StateFlow<List<KitchenWaveTask>> = combine(
        orders,
        menuPrepTimes,
        tickerFlow
    ) { todayOrders, prepMap, now ->
        val readyKeys = todayOrders.flatMap { it.readyItemKeys }.toSet()
        SmartQueueEngine.buildSmartKitchenQueue(
            orders = todayOrders,
            menuPrepTimeMap = prepMap,
            readyItemKeys = readyKeys,
            nowMillis = now
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // 4. Gợi ý gom mẻ nấu trùng món (Dish Batching)
    val batchSuggestions: StateFlow<List<DishBatchSuggestion>> = combine(
        orders,
        menuPrepTimes
    ) { todayOrders, prepMap ->
        val readyKeys = todayOrders.flatMap { it.readyItemKeys }.toSet()
        SmartQueueEngine.extractBatchSuggestions(
            orders = todayOrders,
            menuPrepTimeMap = prepMap,
            readyItemKeys = readyKeys
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // 5. Chẩn đoán tải hệ thống & khung giờ cao điểm theo thời gian thực (20 bàn)
    val systemLoadReport: StateFlow<SystemLoadReport> = combine(
        orders,
        menuPrepTimes,
        tickerFlow
    ) { todayOrders, prepMap, now ->
        val activeTables = todayOrders
            .filter {
                it.status == OrderStatus.CONFIRMED ||
                        it.status == OrderStatus.PREPARING ||
                        it.status == OrderStatus.READY
            }
            .map { it.tableNumber }
            .filter { it.isNotBlank() }
            .distinct()
            .count()

        SmartQueueEngine.diagnoseSystemLoad(
            orders = todayOrders,
            occupiedTablesCount = activeTables,
            totalTablesCount = 20,
            menuPrepTimeMap = prepMap,
            nowMillis = now
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SystemLoadReport(
            timeProfile = OperatingTimeProfile.NORMAL,
            diagnosis = BottleneckDiagnosis.NORMAL,
            activeOrderCount = 0,
            totalPendingDishes = 0,
            estimatedBacklogMinutes = 0,
            tableOccupancyPercent = 0,
            avgMinutesPerOrder = 0,
            recent15MinOrders = 0
        )
    )

    fun updateOrderStatus(orderId: String, newStatus: OrderStatus) {
        viewModelScope.launch {
            repository.updateOrderStatus(orderId, newStatus)
        }
    }

    fun startWave(task: KitchenWaveTask) {
        viewModelScope.launch {
            val targetOrder = orders.value.firstOrNull { it.id == task.orderId }
            if (targetOrder != null && targetOrder.status == OrderStatus.CONFIRMED) {
                repository.updateOrderStatus(task.orderId, OrderStatus.PREPARING)
            }
        }
    }

    /**
     * Đánh dấu hoàn thành trọn vẹn một đợt (Wave 1 hoặc Wave 2)
     */
    fun completeWave(
        task: KitchenWaveTask,
        onResult: (isFullOrderReady: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val targetOrder = orders.value.firstOrNull { it.id == task.orderId } ?: return@launch
            val result = repository.markWaveItemsReady(targetOrder, task.items)
            result.onSuccess { isFullOrderReady ->
                onResult(isFullOrderReady)
            }
        }
    }

    /**
     * Tick hoàn thành lẻ từng món ăn trong đợt
     */
    fun completeSingleItem(
        orderId: String,
        item: OrderItem,
        onResult: (isFullOrderReady: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val targetOrder = orders.value.firstOrNull { it.id == orderId } ?: return@launch
            val result = repository.markWaveItemsReady(targetOrder, listOf(item))
            result.onSuccess { isFullOrderReady ->
                onResult(isFullOrderReady)
            }
        }
    }

    /**
     * Hoàn thành đồng loạt món trùng nhau trên tất cả các đơn đang nấu (Gom mẻ)
     * Nếu onlyStandardItems = true, chỉ tick các phần tiêu chuẩn (không có ghi chú riêng)
     */
    fun completeBatchDish(
        dishName: String,
        onlyStandardItems: Boolean = false,
        onOrderUpdated: (order: Order, completedItems: List<OrderItem>, isFullOrderReady: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val normTarget = dishName.trim().lowercase()
            val candidateOrders = orders.value.filter {
                it.status == OrderStatus.CONFIRMED || it.status == OrderStatus.PREPARING
            }

            candidateOrders.forEach { order ->
                val readySet = order.readyItemKeys.toSet()
                val unreadyMatchingItems = order.items.mapIndexedNotNull { idx, item ->
                    val key = "${order.id}_$idx"
                    val isNameMatch = item.name.trim().lowercase() == normTarget
                    val isNoteAllowed = !onlyStandardItems || item.notes.trim().isEmpty()
                    if (!readySet.contains(key) && isNameMatch && isNoteAllowed) {
                        item
                    } else null
                }

                if (unreadyMatchingItems.isNotEmpty()) {
                    val result = repository.markWaveItemsReady(order, unreadyMatchingItems)
                    result.onSuccess { isFullReady ->
                        onOrderUpdated(order, unreadyMatchingItems, isFullReady)
                    }
                }
            }
        }
    }
}