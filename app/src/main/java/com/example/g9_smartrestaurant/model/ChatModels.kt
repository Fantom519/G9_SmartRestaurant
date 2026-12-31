package com.example.g9_smartrestaurant.model

object ChatChannelType {
    const val CUSTOMER_SUPPORT = "CUSTOMER_SUPPORT" // Customer <-> AI Concierge <-> Staff/Manager
    const val STAFF_KITCHEN = "STAFF_KITCHEN"       // Staff <-> Kitchen (Manager theo dõi/gửi được)
}

object ChatSenderRole {
    const val CUSTOMER = "CUSTOMER"
    const val STAFF = "STAFF"
    const val KITCHEN = "KITCHEN"
    const val MANAGER = "MANAGER"
    const val AI = "AI"
    const val SYSTEM = "SYSTEM"
}

object ChatSupportStatus {
    const val AI_HANDLING = "AI_HANDLING"   // AI đang tự động tư vấn
    const val NEEDS_HUMAN = "NEEDS_HUMAN"   // AI đã chuyển tiếp, chờ người thật tiếp nhận
    const val HUMAN_ACTIVE = "HUMAN_ACTIVE" // Nhân viên / Quản lý đang trực tiếp hỗ trợ
    const val RESOLVED = "RESOLVED"         // Đã xử lý xong
}

/**
 * Thẻ món ăn gợi ý do AI Concierge đính kèm để khách bấm "Thêm vào giỏ" 1 chạm (Chặng 3).
 */
data class ChatSuggestedDish(
    val menuItemId: String = "",
    val name: String = "",
    val price: Double = 0.0,
    val prepTime: Int = 10,
    val reasonTag: String = "" // VD: "Sẵn mẻ (~6p nhanh hơn)" | "Món nhanh 5p"
)

data class ChatMessage(
    val id: String = "",
    val conversationId: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val senderRole: String = ChatSenderRole.CUSTOMER,
    val content: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val quickReply: Boolean = false,
    val suggestedDishes: List<ChatSuggestedDish> = emptyList(),
    val flaggedComplaint: Boolean = false,
    val orderId: String = ""
)

data class ChatConversation(
    val id: String = "",
    val channelType: String = ChatChannelType.CUSTOMER_SUPPORT,
    val customerId: String = "",
    val customerName: String = "",
    val tableNumber: String = "",
    val activeOrderId: String = "",
    val supportStatus: String = ChatSupportStatus.AI_HANDLING,
    val needsHumanSupport: Boolean = false,
    val escalationReason: String = "",
    val escalatedAt: Long = 0L,
    val assignedStaffId: String = "",
    val assignedStaffName: String = "",
    val assignedRole: String = "",
    val lastMessageText: String = "",
    val lastMessageSenderRole: String = "",
    val lastMessageAt: Long = 0L,
    val unreadForCustomer: Int = 0,
    val unreadForStaff: Int = 0,
    val unreadForKitchen: Int = 0,
    val unreadForManager: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)