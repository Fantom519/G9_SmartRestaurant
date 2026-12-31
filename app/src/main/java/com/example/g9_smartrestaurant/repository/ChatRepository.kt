package com.example.g9_smartrestaurant.repository

import android.util.Log
import com.example.g9_smartrestaurant.model.ChatChannelType
import com.example.g9_smartrestaurant.model.ChatConversation
import com.example.g9_smartrestaurant.model.ChatMessage
import com.example.g9_smartrestaurant.model.ChatSenderRole
import com.example.g9_smartrestaurant.model.ChatSuggestedDish
import com.example.g9_smartrestaurant.model.ChatSupportStatus
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.util.Locale

class ChatRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    private val conversationsCollection = firestore.collection("conversations")

    companion object {
        private const val TAG = "ChatRepository"
        const val STAFF_KITCHEN_CONVERSATION_ID = "ops_staff_kitchen"

        fun customerSupportConversationId(customerId: String): String {
            return "support_${customerId.trim()}"
        }
    }

    /**
     * Khởi tạo kênh nội bộ Staff <-> Kitchen nếu chưa tồn tại (không ghi đè tin nhắn cũ).
     */
    suspend fun ensureStaffKitchenChannel(): Result<ChatConversation> {
        return try {
            val docRef = conversationsCollection.document(STAFF_KITCHEN_CONVERSATION_ID)
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existing = snapshot.toObject(ChatConversation::class.java)?.copy(id = snapshot.id)
                    ?: ChatConversation(
                        id = STAFF_KITCHEN_CONVERSATION_ID,
                        channelType = ChatChannelType.STAFF_KITCHEN
                    )
                return Result.success(existing)
            }

            val now = System.currentTimeMillis()
            val channel = ChatConversation(
                id = STAFF_KITCHEN_CONVERSATION_ID,
                channelType = ChatChannelType.STAFF_KITCHEN,
                supportStatus = ChatSupportStatus.HUMAN_ACTIVE,
                updatedAt = now
            )
            docRef.set(channel).await()
            Result.success(channel)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Lấy hoặc tạo kênh hỗ trợ (AI Concierge / Khiếu nại) cho từng khách hàng.
     */
    suspend fun getOrCreateCustomerConversation(
        customerId: String,
        customerName: String,
        tableNumber: String = "",
        activeOrderId: String = ""
    ): Result<ChatConversation> {
        if (customerId.isBlank()) {
            return Result.failure(IllegalArgumentException("customerId không được để trống"))
        }

        return try {
            val convId = customerSupportConversationId(customerId)
            val docRef = conversationsCollection.document(convId)
            val snapshot = docRef.get().await()
            val now = System.currentTimeMillis()

            if (!snapshot.exists()) {
                val newConv = ChatConversation(
                    id = convId,
                    channelType = ChatChannelType.CUSTOMER_SUPPORT,
                    customerId = customerId.trim(),
                    customerName = customerName.trim().ifBlank { "Khách hàng" },
                    tableNumber = tableNumber.trim(),
                    activeOrderId = activeOrderId.trim(),
                    supportStatus = ChatSupportStatus.AI_HANDLING,
                    needsHumanSupport = false,
                    updatedAt = now
                )
                docRef.set(newConv).await()
                return Result.success(newConv)
            }

            val existing = snapshot.toObject(ChatConversation::class.java)?.copy(id = snapshot.id)
                ?: return Result.failure(IllegalStateException("Không thể đọc dữ liệu hội thoại"))

            val metadataUpdates = mutableMapOf<String, Any>()
            val cleanName = customerName.trim()
            val cleanTable = tableNumber.trim()
            val cleanOrderId = activeOrderId.trim()

            if (cleanName.isNotEmpty() && cleanName != existing.customerName) {
                metadataUpdates["customerName"] = cleanName
            }
            if (cleanTable.isNotEmpty() && cleanTable != existing.tableNumber) {
                metadataUpdates["tableNumber"] = cleanTable
            }
            if (cleanOrderId.isNotEmpty() && cleanOrderId != existing.activeOrderId) {
                metadataUpdates["activeOrderId"] = cleanOrderId
            }

            if (metadataUpdates.isNotEmpty()) {
                metadataUpdates["updatedAt"] = now
                docRef.update(metadataUpdates).await()
            }

            Result.success(
                existing.copy(
                    customerName = cleanName.ifEmpty { existing.customerName },
                    tableNumber = cleanTable.ifEmpty { existing.tableNumber },
                    activeOrderId = cleanOrderId.ifEmpty { existing.activeOrderId }
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Gửi tin nhắn + cập nhật tóm tắt hội thoại và đếm chưa đọc trong 1 WriteBatch (chạy ổn kể cả khi mạng chập chờn).
     */
    suspend fun sendMessage(
        conversationId: String,
        channelType: String,
        senderId: String,
        senderName: String,
        senderRole: String,
        content: String,
        quickReply: Boolean = false,
        suggestedDishes: List<ChatSuggestedDish> = emptyList(),
        flaggedComplaint: Boolean = false,
        orderId: String = "",
        alertHumanTeam: Boolean = false
    ): Result<String> {
        val trimmedContent = content.trim()
        if (conversationId.isBlank()) {
            return Result.failure(IllegalArgumentException("conversationId không hợp lệ"))
        }
        if (trimmedContent.isEmpty() && suggestedDishes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Nội dung tin nhắn không được để trống"))
        }

        return try {
            val normalizedRole = senderRole.trim().uppercase(Locale.US)
            val now = System.currentTimeMillis()
            val convRef = conversationsCollection.document(conversationId)
            val msgRef = convRef.collection("messages").document()

            val message = ChatMessage(
                id = msgRef.id,
                conversationId = conversationId,
                senderId = senderId,
                senderName = senderName.trim(),
                senderRole = normalizedRole,
                content = trimmedContent,
                createdAt = now,
                quickReply = quickReply,
                suggestedDishes = suggestedDishes,
                flaggedComplaint = flaggedComplaint,
                orderId = orderId.trim()
            )

            val previewText = trimmedContent.ifEmpty { "Gợi ý ${suggestedDishes.size} món ăn" }.take(120)
            val convUpdates = mutableMapOf<String, Any>(
                "id" to conversationId,
                "channelType" to channelType,
                "lastMessageText" to previewText,
                "lastMessageSenderRole" to normalizedRole,
                "lastMessageAt" to now,
                "updatedAt" to now
            )
            if (orderId.isNotBlank()) {
                convUpdates["activeOrderId"] = orderId.trim()
            }

            // Tăng số tin chưa đọc cho các role phía bên kia
            if (channelType == ChatChannelType.STAFF_KITCHEN) {
                when (normalizedRole) {
                    ChatSenderRole.STAFF -> {
                        convUpdates["unreadForKitchen"] = FieldValue.increment(1)
                    }
                    ChatSenderRole.KITCHEN -> {
                        convUpdates["unreadForStaff"] = FieldValue.increment(1)
                    }
                    ChatSenderRole.MANAGER -> {
                        convUpdates["unreadForStaff"] = FieldValue.increment(1)
                        convUpdates["unreadForKitchen"] = FieldValue.increment(1)
                    }
                }
            } else {
                when (normalizedRole) {
                    ChatSenderRole.CUSTOMER -> {
                        if (alertHumanTeam || flaggedComplaint) {
                            convUpdates["unreadForStaff"] = FieldValue.increment(1)
                            convUpdates["unreadForManager"] = FieldValue.increment(1)
                        }
                    }
                    ChatSenderRole.AI, ChatSenderRole.STAFF, ChatSenderRole.MANAGER -> {
                        convUpdates["unreadForCustomer"] = FieldValue.increment(1)
                    }
                }
            }

            val batch = firestore.batch()
            batch.set(msgRef, message)
            batch.set(convRef, convUpdates, SetOptions.merge())
            batch.commit().await()

            Result.success(msgRef.id)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * AI Concierge chuyển tiếp khiếu nại / dị ứng / yêu cầu hoàn tiền sang Nhân viên & Quản lý.
     */
    suspend fun escalateToHuman(
        conversationId: String,
        reason: String,
        activeOrderId: String = ""
    ): Result<Unit> {
        return try {
            val cleanReason = reason.trim().ifBlank { "Khách cần nhân viên hỗ trợ trực tiếp" }
            val now = System.currentTimeMillis()
            val convRef = conversationsCollection.document(conversationId)
            val sysMsgRef = convRef.collection("messages").document()

            val systemMessage = ChatMessage(
                id = sysMsgRef.id,
                conversationId = conversationId,
                senderId = "system",
                senderName = "Hệ thống",
                senderRole = ChatSenderRole.SYSTEM,
                content = "Đã chuyển cuộc trò chuyện cho nhân viên hỗ trợ. Lý do: $cleanReason",
                createdAt = now,
                flaggedComplaint = true,
                orderId = activeOrderId.trim()
            )

            val updates = mutableMapOf<String, Any>(
                "supportStatus" to ChatSupportStatus.NEEDS_HUMAN,
                "needsHumanSupport" to true,
                "escalationReason" to cleanReason,
                "escalatedAt" to now,
                "unreadForStaff" to FieldValue.increment(1),
                "unreadForManager" to FieldValue.increment(1),
                "lastMessageText" to "[Cần hỗ trợ] $cleanReason".take(120),
                "lastMessageSenderRole" to ChatSenderRole.SYSTEM,
                "lastMessageAt" to now,
                "updatedAt" to now
            )
            if (activeOrderId.isNotBlank()) {
                updates["activeOrderId"] = activeOrderId.trim()
            }

            val batch = firestore.batch()
            batch.set(convRef, updates, SetOptions.merge())
            batch.set(sysMsgRef, systemMessage)
            batch.commit().await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Nhân viên hoặc Quản lý nhận xử lý ticket khiếu nại (dùng Transaction chống 2 người nhận trùng).
     */
    suspend fun claimSupportTicket(
        conversationId: String,
        handlerId: String,
        handlerName: String,
        handlerRole: String
    ): Result<Unit> {
        return try {
            val normalizedRole = handlerRole.trim().uppercase(Locale.US)
            val cleanName = handlerName.trim().ifBlank { "Nhân viên" }
            val convRef = conversationsCollection.document(conversationId)
            val sysMsgRef = convRef.collection("messages").document()
            val now = System.currentTimeMillis()

            firestore.runTransaction { transaction ->
                val snapshot = transaction.get(convRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Cuộc trò chuyện không tồn tại")
                }

                val currentStatus = snapshot.getString("supportStatus") ?: ChatSupportStatus.AI_HANDLING
                val currentAssignedId = snapshot.getString("assignedStaffId").orEmpty()
                val currentAssignedName = snapshot.getString("assignedStaffName").orEmpty()
                    .ifBlank { "nhân viên khác" }

                if (currentStatus == ChatSupportStatus.HUMAN_ACTIVE &&
                    currentAssignedId.isNotBlank() &&
                    currentAssignedId != handlerId &&
                    normalizedRole != ChatSenderRole.MANAGER
                ) {
                    throw IllegalStateException("Hội thoại đang được $currentAssignedName hỗ trợ")
                }

                val systemText = "$cleanName đã tiếp nhận hỗ trợ."
                val systemMessage = ChatMessage(
                    id = sysMsgRef.id,
                    conversationId = conversationId,
                    senderId = "system",
                    senderName = "Hệ thống",
                    senderRole = ChatSenderRole.SYSTEM,
                    content = systemText,
                    createdAt = now
                )

                val updates = mutableMapOf<String, Any>(
                    "supportStatus" to ChatSupportStatus.HUMAN_ACTIVE,
                    "needsHumanSupport" to true,
                    "assignedStaffId" to handlerId,
                    "assignedStaffName" to cleanName,
                    "assignedRole" to normalizedRole,
                    "lastMessageText" to systemText,
                    "lastMessageSenderRole" to ChatSenderRole.SYSTEM,
                    "lastMessageAt" to now,
                    "updatedAt" to now
                )

                when (normalizedRole) {
                    ChatSenderRole.STAFF -> updates["unreadForStaff"] = 0
                    ChatSenderRole.MANAGER -> updates["unreadForManager"] = 0
                }

                transaction.update(convRef, updates)
                transaction.set(sysMsgRef, systemMessage)
                Unit
            }.await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Đóng yêu cầu hỗ trợ, giữ lại lý do để Quản lý xem lại nếu cần.
     */
    suspend fun resolveSupportTicket(
        conversationId: String,
        resolverName: String
    ): Result<Unit> {
        return try {
            val cleanName = resolverName.trim().ifBlank { "Nhân viên" }
            val now = System.currentTimeMillis()
            val convRef = conversationsCollection.document(conversationId)
            val sysMsgRef = convRef.collection("messages").document()
            val systemText = "$cleanName đã hoàn tất hỗ trợ. Bạn có thể tiếp tục hỏi trợ lý AI bất cứ lúc nào."

            val systemMessage = ChatMessage(
                id = sysMsgRef.id,
                conversationId = conversationId,
                senderId = "system",
                senderName = "Hệ thống",
                senderRole = ChatSenderRole.SYSTEM,
                content = systemText,
                createdAt = now
            )

            val batch = firestore.batch()
            batch.update(
                convRef,
                mapOf(
                    "supportStatus" to ChatSupportStatus.RESOLVED,
                    "needsHumanSupport" to false,
                    "unreadForStaff" to 0,
                    "unreadForManager" to 0,
                    "lastMessageText" to systemText.take(120),
                    "lastMessageSenderRole" to ChatSenderRole.SYSTEM,
                    "lastMessageAt" to now,
                    "updatedAt" to now
                )
            )
            batch.set(sysMsgRef, systemMessage)
            batch.commit().await()

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Đưa hội thoại quay lại chế độ AI Concierge khi khách mở lượt hỏi mới sau khi RESOLVED.
     */
    suspend fun reopenWithAi(conversationId: String): Result<Unit> {
        return try {
            conversationsCollection.document(conversationId)
                .update(
                    mapOf(
                        "supportStatus" to ChatSupportStatus.AI_HANDLING,
                        "needsHumanSupport" to false,
                        "escalationReason" to "",
                        "assignedStaffId" to "",
                        "assignedStaffName" to "",
                        "assignedRole" to "",
                        "updatedAt" to System.currentTimeMillis()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Đánh dấu đã đọc theo từng vai trò.
     */
    suspend fun markConversationRead(conversationId: String, readerRole: String): Result<Unit> {
        val fieldName = when (readerRole.trim().uppercase(Locale.US)) {
            ChatSenderRole.CUSTOMER -> "unreadForCustomer"
            ChatSenderRole.STAFF -> "unreadForStaff"
            ChatSenderRole.KITCHEN -> "unreadForKitchen"
            ChatSenderRole.MANAGER -> "unreadForManager"
            else -> return Result.success(Unit)
        }

        return try {
            conversationsCollection.document(conversationId)
                .update(fieldName, 0)
                .await()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "Bỏ qua markConversationRead($conversationId): ${e.message}")
            Result.success(Unit)
        }
    }

    /**
     * Lắng nghe danh sách tin nhắn theo thứ tự thời gian (chỉ 1 field orderBy nên không cần Composite Index).
     */
    fun observeMessages(conversationId: String): Flow<List<ChatMessage>> = callbackFlow {
        val listener = conversationsCollection.document(conversationId)
            .collection("messages")
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val messages = snapshot?.documents?.mapNotNull { doc ->
                    doc.toObject(ChatMessage::class.java)?.copy(id = doc.id)
                }.orEmpty()
                trySend(messages)
            }

        awaitClose { listener.remove() }
    }

    fun observeConversationById(conversationId: String): Flow<ChatConversation?> = callbackFlow {
        val listener = conversationsCollection.document(conversationId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val conv = if (snapshot != null && snapshot.exists()) {
                    snapshot.toObject(ChatConversation::class.java)?.copy(id = snapshot.id)
                } else {
                    null
                }
                trySend(conv)
            }

        awaitClose { listener.remove() }
    }

    /**
     * Lắng nghe hộp thư hỗ trợ khách hàng cho Staff / Manager (lọc 1 field, sắp xếp ở client).
     * Ưu tiên đẩy các hội thoại đang chờ người thật lên đầu danh sách.
     */
    fun observeCustomerSupportConversations(
        onlyNeedsHuman: Boolean = false
    ): Flow<List<ChatConversation>> = callbackFlow {
        val listener = conversationsCollection
            .whereEqualTo("channelType", ChatChannelType.CUSTOMER_SUPPORT)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val raw = snapshot?.documents?.mapNotNull { doc ->
                    doc.toObject(ChatConversation::class.java)?.copy(id = doc.id)
                }.orEmpty()

                val filtered = if (onlyNeedsHuman) {
                    raw.filter {
                        it.needsHumanSupport ||
                                it.supportStatus == ChatSupportStatus.NEEDS_HUMAN ||
                                it.supportStatus == ChatSupportStatus.HUMAN_ACTIVE
                    }
                } else {
                    raw
                }

                val sorted = filtered.sortedWith(
                    compareByDescending<ChatConversation> { it.needsHumanSupport }
                        .thenByDescending { it.lastMessageAt }
                )
                trySend(sorted)
            }

        awaitClose { listener.remove() }
    }
}