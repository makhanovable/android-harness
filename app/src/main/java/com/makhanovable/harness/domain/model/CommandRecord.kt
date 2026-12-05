package com.makhanovable.harness.domain.model

data class CommandRecord(
    val id: Long,
    val text: String,
    val status: CommandStatus,
    val result: String?,
    val createdAt: Long,
)

enum class CommandStatus { RUNNING, SUCCESS, FAILED, CANCELLED }
