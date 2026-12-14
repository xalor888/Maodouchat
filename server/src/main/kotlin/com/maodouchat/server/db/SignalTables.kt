package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/**
 * Signal 密钥存储表
 */
object SignalKeys : Table("signal_keys") {
    val id = varchar("id", 100)
    val userId = varchar("user_id", 50) references Users.id
    val deviceId = integer("device_id").default(1)
    val keyType = varchar("key_type", 50) // "identity_key", "signed_pre_key", "pre_key"
    val keyData = text("key_data") // Base64 编码的公钥数据
    val keyId = integer("key_id").nullable() // PreKey ID / SignedPreKey ID
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)

    // getBundle 按 (userId, deviceId, keyType) 查 → 复合索引，消息加解密必走
    init {
        index("idx_signal_keys_user_device_type", false, userId, deviceId, keyType)
    }
}

/**
 * Signal 设备元数据。只保存展示信息和时间，不保存私钥材料。
 */
object SignalDevices : Table("signal_devices") {
    val userId = varchar("user_id", 50) references Users.id
    val deviceId = integer("device_id")
    val deviceName = varchar("device_name", 80).default("我的设备")
    val status = varchar("status", 20).default("CONFIRMED")
    val confirmedAt = long("confirmed_at").nullable()
    val confirmedByDeviceId = integer("confirmed_by_device_id").nullable()
    val createdAt = long("created_at").default(System.currentTimeMillis())
    val lastSeenAt = long("last_seen_at").default(System.currentTimeMillis())
    override val primaryKey = PrimaryKey(userId, deviceId)

    init {
        index("idx_signal_devices_user", false, userId)
        index("idx_signal_devices_user_status", false, userId, status)
    }
}

/**
 * WebRTC 信令消息表
 */
object SignalingMessages : Table("signaling_messages") {
    val id = varchar("id", 100)
    val fromUserId = varchar("from_user_id", 50) references Users.id
    val toUserId = varchar("to_user_id", 50) references Users.id
    val callId = varchar("call_id", 100).default("")
    val groupId = varchar("group_id", 100).default("")
    val groupMemberIds = text("group_member_ids").default("")
    val groupInvite = bool("group_invite").default(false)
    val type = varchar("type", 30) // "offer", "answer", "ice-candidate", "hang-up"
    val payload = text("payload") // SDP 或 ICE 数据
    val epoch = long("epoch").default(0L)
    val sequence = long("seq_no").default(0L)
    val idempotencyKey = varchar("idempotency_key", 200).default("")
    val timestamp = long("timestamp")
    override val primaryKey = PrimaryKey(id)

    // consumeForUser 按 toUserId + timestamp ASC 查询 → 复合索引避免全表扫描
    init {
        index("idx_signaling_to_user_ts", false, toUserId, timestamp)
        index("idx_signaling_call", false, callId, fromUserId, toUserId)
        index("idx_signaling_group_call", false, groupId, callId)
    }
}

/**
 * 通话信令单调准入水位：每个 (发送方, callId, 收件人) 独立一行。
 * 收件人必须在主键里：群呼时同一发送方向多名成员各自发送独立信令流，成员 B 的序号
 * 不得推进成员 C 的水位（P1-CALL-01）。旧行的 to_user_id 为空串，只待 TTL 清理。
 *
 * 与 [SignalingMessages] 解耦：接收端 consume 只删队列表，不动水位；终端信令清同 call 的
 * 队列行也不清水位。只有超过 [com.maodouchat.server.repository.SignalingRepository.WATERMARK_TTL_MS]
 * 的水位会被后台清扫，避免「延迟超过保留期的旧信令重新被接受」之外的表膨胀。
 *
 * (0,0) 是遗留客户端，按 [com.maodouchat.server.service.CallSignalingOrderPolicy] 始终放行，
 * 不写水位。
 */
object SignalingWatermarks : Table("signaling_watermarks") {
    val fromUserId = varchar("from_user_id", 50) references Users.id
    val callId = varchar("call_id", 100)
    val toUserId = varchar("to_user_id", 50).default("")
    val maxEpoch = long("max_epoch").default(0L)
    val maxSequence = long("max_sequence").default(0L)
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(fromUserId, callId, toUserId)

    init {
        index("idx_signaling_watermarks_updated", false, updatedAt)
    }
}
