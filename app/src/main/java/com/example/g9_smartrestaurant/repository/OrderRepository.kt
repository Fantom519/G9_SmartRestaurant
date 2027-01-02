package com.example.g9_smartrestaurant.repository

import android.util.Log
import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import com.example.g9_smartrestaurant.model.PaymentMethod
import com.example.g9_smartrestaurant.model.PaymentStatus
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.Locale

class OrderRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private val ordersCollection = firestore.collection("orders")
    private val menuCollection = firestore.collection("menu_items")

    suspend fun placeOrder(order: Order): Result<String> {
        return try {
            val docRef = ordersCollection.document()
            val orderWithId = order.copy(
                id = docRef.id,
                paymentStatus = PaymentStatus.UNPAID
            )
            docRef.set(orderWithId).await()
            Result.success(docRef.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateOrderStatus(orderId: String, newStatus: OrderStatus): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)
            val now = System.currentTimeMillis()
            val updates = mutableMapOf<String, Any>("status" to newStatus.name)

            when (newStatus) {
                OrderStatus.CONFIRMED -> updates["confirmedAt"] = now
                OrderStatus.READY -> updates["readyAt"] = now
                OrderStatus.SERVED -> updates["servedAt"] = now
                else -> Unit
            }

            orderRef.update(updates).await()

            // SERVED vẫn giữ bàn OCCUPIED; chỉ trả bàn khi COMPLETED hoặc CANCELLED
            if (newStatus == OrderStatus.COMPLETED || newStatus == OrderStatus.CANCELLED) {
                val snapshot = orderRef.get().await()
                val tableNumber = snapshot.getString("tableNumber") ?: ""
                releaseTableIfNoActiveOrders(tableNumber)
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Đánh dấu hoàn thành một đợt món (Wave) trong đơn hàng bằng FieldValue.arrayUnion.
     * Trả về Result.success(true) nếu TOÀN BỘ đơn đã xong, false nếu chỉ xong một phần.
     */
    suspend fun markWaveItemsReady(order: Order, waveItems: List<OrderItem>): Result<Boolean> {
        return try {
            val orderRef = ordersCollection.document(order.id)

            val isFullOrderReady = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                val currentOrder = snapshot.toObject(Order::class.java)?.copy(id = snapshot.id)
                    ?: throw IllegalStateException("Đơn hàng không tồn tại")

                if (currentOrder.status.name !in OrderStatus.KITCHEN_STATUS_NAMES) {
                    throw IllegalStateException(
                        "Không thể cập nhật món cho đơn ở trạng thái ${currentOrder.status.name}"
                    )
                }

                val validKeys = currentOrder.items.indices.map { "${currentOrder.id}_$it" }.toSet()
                val knownKeys = currentOrder.readyItemKeys.filter { it in validKeys }.toMutableSet()
                val newKeys = mutableListOf<String>()

                waveItems.forEach { targetItem ->
                    val matchedKey = currentOrder.items.indices.firstOrNull { idx ->
                        val key = "${currentOrder.id}_$idx"
                        !knownKeys.contains(key) &&
                                currentOrder.items[idx].name == targetItem.name &&
                                currentOrder.items[idx].quantity == targetItem.quantity &&
                                currentOrder.items[idx].notes.trim() == targetItem.notes.trim()
                    }?.let { "${currentOrder.id}_$it" }

                    if (matchedKey != null) {
                        knownKeys.add(matchedKey)
                        newKeys.add(matchedKey)
                    }
                }

                val allDone = currentOrder.items.isNotEmpty() && knownKeys.size >= currentOrder.items.size
                val nextStatus = if (allDone) OrderStatus.READY.name else OrderStatus.PREPARING.name

                if (newKeys.isEmpty() && currentOrder.status.name == nextStatus) {
                    return@runTransaction allDone
                }

                val updates = mutableMapOf<String, Any>("status" to nextStatus)
                if (newKeys.isNotEmpty()) {
                    updates["readyItemKeys"] = FieldValue.arrayUnion(*newKeys.toTypedArray())
                }
                if (allDone && currentOrder.readyAt == 0L) {
                    updates["readyAt"] = System.currentTimeMillis()
                }

                transaction.update(orderRef, updates)
                allDone
            }.await()

            Result.success(isFullOrderReady)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Đánh dấu hoàn thành danh sách key món cụ thể ("${orderId}_$index") nguyên tử bằng arrayUnion.
     * Dùng chung cho tick lẻ từng món và gom mẻ ở Kitchen.
     */
    suspend fun markItemKeysReady(orderId: String, itemKeys: List<String>): Result<Boolean> {
        return try {
            val orderRef = ordersCollection.document(orderId)

            val isFullOrderReady = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                val currentOrder = snapshot.toObject(Order::class.java)?.copy(id = snapshot.id)
                    ?: throw IllegalStateException("Đơn hàng không tồn tại")

                if (currentOrder.status.name !in OrderStatus.KITCHEN_STATUS_NAMES) {
                    throw IllegalStateException(
                        "Không thể cập nhật món cho đơn ở trạng thái ${currentOrder.status.name}"
                    )
                }

                val validKeys = currentOrder.items.indices.map { "${currentOrder.id}_$it" }.toSet()
                val existingKeys = currentOrder.readyItemKeys.intersect(validKeys)
                val newKeys = itemKeys.filter { it in validKeys && it !in existingKeys }.distinct()
                val totalDoneCount = (existingKeys + newKeys).size

                val allDone = currentOrder.items.isNotEmpty() && totalDoneCount >= currentOrder.items.size
                val nextStatus = if (allDone) OrderStatus.READY.name else OrderStatus.PREPARING.name

                if (newKeys.isEmpty() && currentOrder.status.name == nextStatus) {
                    return@runTransaction allDone
                }

                val updates = mutableMapOf<String, Any>("status" to nextStatus)
                if (newKeys.isNotEmpty()) {
                    updates["readyItemKeys"] = FieldValue.arrayUnion(*newKeys.toTypedArray())
                }
                if (allDone && currentOrder.readyAt == 0L) {
                    updates["readyAt"] = System.currentTimeMillis()
                }

                transaction.update(orderRef, updates)
                allDone
            }.await()

            Result.success(isFullOrderReady)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Lắng nghe thời gian nấu chuẩn (prepTime) của từng món từ menu_items.
     */
    fun observeMenuPrepTimes() = callbackFlow {
        val listener = menuCollection.addSnapshotListener { snapshot, error ->
            if (error != null) {
                trySend(emptyMap<String, Int>())
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val map = mutableMapOf<String, Int>()
                snapshot.documents.forEach { doc ->
                    val name = doc.getString("name")?.trim()?.lowercase()
                    val prep = (doc.getLong("prepTime") ?: 10L).toInt()
                    if (!name.isNullOrBlank()) {
                        map[name] = prep
                    }
                }
                trySend(map)
            }
        }
        awaitClose { listener.remove() }
    }

    fun observeActiveOrders(): Flow<List<Order>> = callbackFlow {
        val listener: ListenerRegistration = ordersCollection
            .whereIn("status", OrderStatus.ACTIVE_STATUS_NAMES)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    val orders = snapshot.documents.mapNotNull { doc ->
                        doc.toObject(Order::class.java)?.copy(id = doc.id)
                    }
                    trySend(orders)
                }
            }

        awaitClose { listener.remove() }
    }

    fun observeOrderById(orderId: String): Flow<Order?> = callbackFlow {
        val listener = ordersCollection.document(orderId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val order = if (snapshot != null && snapshot.exists()) {
                    snapshot.toObject(Order::class.java)?.copy(id = snapshot.id)
                } else {
                    null
                }
                trySend(order)
            }

        awaitClose { listener.remove() }
    }

    suspend fun confirmOrder(orderId: String): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)

            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Đơn hàng không tồn tại")
                }

                val currentStatus = snapshot.getString("status")
                if (currentStatus != OrderStatus.PLACED.name) {
                    throw IllegalStateException("Chỉ có thể xác nhận đơn đang chờ")
                }

                transaction.update(
                    orderRef,
                    mapOf(
                        "status" to OrderStatus.CONFIRMED.name,
                        "confirmedAt" to System.currentTimeMillis()
                    )
                )
                Unit
            }.await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Nhân viên bưng món xong chuyển đơn sang SERVED (chờ thanh toán, chưa trả bàn).
     */
    suspend fun serveOrder(orderId: String): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)

            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Đơn hàng không tồn tại")
                }

                val currentStatus = snapshot.getString("status")
                if (currentStatus != OrderStatus.READY.name) {
                    throw IllegalStateException("Chỉ có thể xác nhận đã phục vụ đơn ở trạng thái READY")
                }

                transaction.update(
                    orderRef,
                    mapOf(
                        "status" to OrderStatus.SERVED.name,
                        "servedAt" to System.currentTimeMillis()
                    )
                )
                Unit
            }.await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Xác nhận thanh toán (CASH / VIETQR), chuyển sang COMPLETED và tự động trả bàn nếu hết đơn active.
     */
    suspend fun completePayment(
        orderId: String,
        paymentMethod: String,
        staffId: String = ""
    ): Result<Unit> {
        val normalizedMethod = paymentMethod.trim().uppercase(Locale.US)
        if (normalizedMethod !in PaymentMethod.VALID_METHODS) {
            return Result.failure(
                IllegalArgumentException("Phương thức thanh toán không hợp lệ: $paymentMethod")
            )
        }

        return try {
            val orderRef = ordersCollection.document(orderId)

            val tableNumber = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Đơn hàng không tồn tại")
                }

                val currentStatus = snapshot.getString("status")
                if (currentStatus != OrderStatus.SERVED.name) {
                    throw IllegalStateException("Chỉ có thể thanh toán đơn đã phục vụ (SERVED)")
                }

                val currentPaymentStatus = snapshot.getString("paymentStatus") ?: PaymentStatus.UNPAID
                if (currentPaymentStatus == PaymentStatus.PAID) {
                    throw IllegalStateException("Đơn hàng này đã được thanh toán")
                }

                transaction.update(
                    orderRef,
                    mapOf(
                        "status" to OrderStatus.COMPLETED.name,
                        "paymentStatus" to PaymentStatus.PAID,
                        "paymentMethod" to normalizedMethod,
                        "paidAt" to System.currentTimeMillis(),
                        "paidBy" to staffId
                    )
                )
                snapshot.getString("tableNumber") ?: ""
            }.await()

            releaseTableIfNoActiveOrders(tableNumber)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @Deprecated(
        message = "Dùng serveOrder() khi phục vụ xong và completePayment() khi xác nhận thanh toán.",
        replaceWith = ReplaceWith("completePayment(orderId, PaymentMethod.CASH)")
    )
    suspend fun completeOrder(orderId: String): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)

            val tableNumber = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Đơn hàng không tồn tại")
                }

                val currentStatus = snapshot.getString("status")
                if (currentStatus != OrderStatus.READY.name && currentStatus != OrderStatus.SERVED.name) {
                    throw IllegalStateException("Chỉ có thể hoàn tất đơn ở trạng thái READY hoặc SERVED")
                }

                val now = System.currentTimeMillis()
                val currentMethod = snapshot.getString("paymentMethod").orEmpty()
                transaction.update(
                    orderRef,
                    mapOf(
                        "status" to OrderStatus.COMPLETED.name,
                        "paymentStatus" to PaymentStatus.PAID,
                        "paymentMethod" to currentMethod.ifBlank { PaymentMethod.CASH },
                        "paidAt" to now
                    )
                )
                snapshot.getString("tableNumber") ?: ""
            }.await()

            releaseTableIfNoActiveOrders(tableNumber)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun releaseTableIfNoActiveOrders(tableNumber: String) {
        if (tableNumber.isBlank()) return
        try {
            val remainingActive = ordersCollection
                .whereEqualTo("tableNumber", tableNumber)
                .whereIn("status", OrderStatus.ACTIVE_STATUS_NAMES)
                .get()
                .await()

            if (remainingActive.isEmpty) {
                val tableIndex = tableNumber.filter { it.isDigit() }.toIntOrNull()
                if (tableIndex != null && tableIndex in 1..20) {
                    val docId = "table_%02d".format(Locale.US, tableIndex)
                    firestore.collection("tables").document(docId)
                        .set(
                            mapOf(
                                "tableNumber" to "Bàn %02d".format(Locale.US, tableIndex),
                                "status" to "EMPTY"
                            ),
                            SetOptions.merge()
                        )
                        .await()
                }
            }
        } catch (e: Exception) {
            Log.e("OrderRepository", "Không thể giải phóng bàn '$tableNumber'", e)
        }
    }

    fun observeOrderHistory(): Flow<List<Order>> = callbackFlow {
        val listener = ordersCollection
            .whereIn("status", OrderStatus.HISTORY_STATUS_NAMES)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }

                if (snapshot != null) {
                    val orders = snapshot.documents.mapNotNull { doc ->
                        doc.toObject(Order::class.java)?.copy(id = doc.id)
                    }
                    trySend(orders)
                }
            }

        awaitClose { listener.remove() }
    }
}