package com.maodouchat.core.model

// 每字节固定两位小写十六进制，不补零会导致 0x0A 变成 "a" 并破坏长度约定。
internal fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
