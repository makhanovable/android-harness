package com.makhanovable.harness.data.local

import com.makhanovable.harness.domain.model.CommandRecord
import com.makhanovable.harness.domain.model.CommandStatus
import com.makhanovable.harness.domain.repository.CommandRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CommandRepositoryImpl @Inject constructor(
    private val dao: CommandDao,
) : CommandRepository {

    private val staleMutex = Mutex()
    private var staleCleaned = false

    override fun observeRecent(limit: Int): Flow<List<CommandRecord>> =
        dao.observeRecent(limit).map { list -> list.map { it.toDomain() } }

    override suspend fun create(text: String): Long {
        staleMutex.withLock {
            if (!staleCleaned) {
                dao.failStale()
                staleCleaned = true
            }
        }
        return dao.insert(
            CommandEntity(
                text = text,
                status = CommandStatus.RUNNING.name,
                result = null,
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    override suspend fun finish(id: Long, status: CommandStatus, result: String) =
        dao.finish(id, status.name, result)

    override suspend fun clear() = dao.clear()

    private fun CommandEntity.toDomain() = CommandRecord(
        id = id,
        text = text,
        status = runCatching { CommandStatus.valueOf(status) }.getOrDefault(CommandStatus.FAILED),
        result = result,
        createdAt = createdAt,
    )
}
