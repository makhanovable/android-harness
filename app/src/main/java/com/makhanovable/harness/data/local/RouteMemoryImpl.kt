package com.makhanovable.harness.data.local

import com.makhanovable.harness.domain.model.LearnedRoute
import com.makhanovable.harness.domain.repository.RouteMemory
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Routes are matched by the words two commands share. Numbers are ignored, so
 * "переведи нурлану 1000" and "переведи асель 500" count as the same kind of command.
 */
@Singleton
class RouteMemoryImpl @Inject constructor(
    private val dao: RouteDao,
) : RouteMemory {

    override suspend fun recall(command: String, limit: Int): List<LearnedRoute> {
        val wanted = words(command)
        if (wanted.isEmpty()) return emptyList()
        return dao.recent(MAX_ROUTES)
            .map { it to similarity(wanted, words(it.command)) }
            .filter { it.second >= MIN_SIMILARITY }
            .sortedWith(compareByDescending<Pair<RouteEntity, Double>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit)
            .map { (entity, _) -> LearnedRoute(entity.command, entity.steps.lines().filter(String::isNotBlank)) }
    }

    override suspend fun remember(route: LearnedRoute) {
        if (route.steps.isEmpty()) return
        val key = tokens(route.command).joinToString(" ")
        if (key.isEmpty()) return
        val previous = dao.find(key)
        dao.upsert(
            RouteEntity(
                key = key,
                command = route.command,
                steps = route.steps.joinToString("\n"),
                successCount = (previous?.successCount ?: 0) + 1,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    override suspend fun clear() = dao.clear()

    private fun tokens(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun words(text: String): Set<String> =
        tokens(text).filter { token -> token.length > 1 && token.any(Char::isLetter) }.toSet()

    private fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val common = a.count { it in b }
        return common.toDouble() / (a.size + b.size - common)
    }

    private companion object {
        const val MAX_ROUTES = 300
        const val MIN_SIMILARITY = 0.34
    }
}
