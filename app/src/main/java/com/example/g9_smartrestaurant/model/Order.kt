package com.example.g9_smartrestaurant.model

object PaymentStatus {
    const val UNPAID = "UNPAID"
    const val PAID = "PAID"
}

object PaymentMethod {
    const val CASH = "CASH"
    const val VIETQR = "VIETQR"

    val VALID_METHODS = setOf(CASH, VIETQR)
}

data class Order(
    val id: String = "",
    val customerId: String = "",
    val tableNumber: String = "",
    val status: OrderStatus = OrderStatus.PLACED,
    val total: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis(),
    val eta: Int = 0,
    val items: List<OrderItem> = emptyList(),
    val readyItemKeys: List<String> = emptyList(),
    val cancelReason: String = "",
    val confirmedAt: Long = 0L,
    val readyAt: Long = 0L,
    val servedAt: Long = 0L,
    val paymentStatus: String = PaymentStatus.UNPAID,
    val paymentMethod: String = "",
    val paidAt: Long = 0L,
    val paidBy: String = ""
)