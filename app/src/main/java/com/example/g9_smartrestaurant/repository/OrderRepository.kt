package com.example.g9_smartrestaurant.repository

import com.example.g9_smartrestaurant.model.Order
import com.example.g9_smartrestaurant.model.OrderItem
import com.example.g9_smartrestaurant.model.OrderStatus
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class OrderRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private val ordersCollection = firestore.collection("orders")
    private val menuCollection = firestore.collection("menu_items")

    suspend fun placeOrder(order: Order): Result<String> {
        return try {
            val docRef = ordersCollection.document()
            val orderWithId = order.copy(id = docRef.id)
            docRef.set(orderWithId).await()
            Result.success(docRef.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateOrderStatus(orderId: String, newStatus: OrderStatus): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)
            orderRef.update("status", newStatus.name).await()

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
     * Đánh dấu hoàn thành một đợt món (Wave) trong đơn hàng.
     * Trả về Result.success(true) nếu TOÀN BỘ đơn đã xong, false nếu chỉ xong một đợt (món đầu).
     */
    suspend fun markWaveItemsReady(order: Order, waveItems: List<OrderItem>): Result<Boolean> {
        return try {
            val orderRef = ordersCollection.document(order.id)

            val isFullOrderReady = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)
                val currentOrder = snapshot.toObject(Order::class.java)?.copy(id = snapshot.id)
                    ?: throw IllegalStateException("Đơn hàng không tồn tại")

                val updatedKeys = currentOrder.readyItemKeys.toMutableSet()

                // Khớp từng món trong đợt với vị trí index chưa hoàn thành của đơn hàng
                waveItems.forEach { targetItem ->
                    val matchedIndex = currentOrder.items.indices.firstOrNull { idx ->
                        val key = "${currentOrder.id}_$idx"
                        !updatedKeys.contains(key) &&
                                currentOrder.items[idx].name == targetItem.name &&
                                currentOrder.items[idx].quantity == targetItem.quantity
                    }
                    if (matchedIndex != null) {
                        updatedKeys.add("${currentOrder.id}_$matchedIndex")
                    }
                }

                val allDone = updatedKeys.size >= currentOrder.items.size
                val nextStatus = if (allDone) OrderStatus.READY.name else OrderStatus.PREPARING.name

                transaction.update(
                    orderRef,
                    mapOf(
                        "readyItemKeys" to updatedKeys.toList(),
                        "status" to nextStatus
                    )
                )

                allDone
            }.await()

            Result.success(isFullOrderReady)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Lắng nghe thời gian nấu chuẩn (prepTime) của từng món từ menu_items
     */
    fun observeMenuPrepTimes()=  callbackFlow {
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
            .whereIn("status", listOf(
                OrderStatus.PLACED.name,
                OrderStatus.CONFIRMED.name,
                OrderStatus.PREPARING.name,
                OrderStatus.READY.name
            ))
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
                val order = snapshot?.toObject(Order::class.java)?.copy(id = snapshot.id)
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

                transaction.update(orderRef, "status", OrderStatus.CONFIRMED.name)
                Unit
            }.await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun completeOrder(orderId: String): Result<Unit> {
        return try {
            val orderRef = ordersCollection.document(orderId)

            val tableNumber = firestore.runTransaction { transaction ->
                val snapshot = transaction.get(orderRef)

                if (!snapshot.exists()) {
                    throw IllegalStateException("Đơn hàng không tồn tại")
                }

                val currentStatus = snapshot.getString("status")

                if (currentStatus != OrderStatus.READY.name) {
                    throw IllegalStateException("Chỉ có thể hoàn tất đơn ở trạng thái READY")
                }

                transaction.update(orderRef, "status", OrderStatus.COMPLETED.name)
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
                .whereIn(
                    "status",
                    listOf(
                        OrderStatus.PLACED.name,
                        OrderStatus.CONFIRMED.name,
                        OrderStatus.PREPARING.name,
                        OrderStatus.READY.name
                    )
                )
                .get()
                .await()

            if (remainingActive.isEmpty) {
                val tableIndex = tableNumber.filter { it.isDigit() }.toIntOrNull()
                if (tableIndex != null && tableIndex in 1..20) {
                    val docId = "table_%02d".format(tableIndex)
                    firestore.collection("tables").document(docId)
                        .set(
                            mapOf(
                                "tableNumber" to "Bàn %02d".format(tableIndex),
                                "status" to "EMPTY"
                            ),
                            com.google.firebase.firestore.SetOptions.merge()
                        )
                        .await()
                }
            }
        } catch (_: Exception) {
        }
    }

    fun observeOrderHistory(): Flow<List<Order>> = callbackFlow {
        val listener = ordersCollection
            .whereIn(
                "status",
                listOf(
                    OrderStatus.COMPLETED.name,
                    OrderStatus.CANCELLED.name
                )
            )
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