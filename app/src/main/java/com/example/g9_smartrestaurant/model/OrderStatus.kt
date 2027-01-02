package com.example.g9_smartrestaurant.model

enum class OrderStatus {
    PLACED,
    CONFIRMED,
    PREPARING,
    READY,
    SERVED,
    COMPLETED,
    CANCELLED;

    companion object {
        val ACTIVE_STATUS_NAMES = listOf(
            PLACED.name,
            CONFIRMED.name,
            PREPARING.name,
            READY.name,
            SERVED.name
        )

        val KITCHEN_STATUS_NAMES = listOf(
            CONFIRMED.name,
            PREPARING.name,
            READY.name
        )

        val HISTORY_STATUS_NAMES = listOf(
            COMPLETED.name,
            CANCELLED.name
        )
    }
}