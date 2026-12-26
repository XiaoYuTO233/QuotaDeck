package io.github.xiaoyuto233.quotadeck.data.repository

import io.github.xiaoyuto233.quotadeck.data.local.db.CustomScriptDao
import io.github.xiaoyuto233.quotadeck.data.local.db.CustomScriptEntity
import io.github.xiaoyuto233.quotadeck.domain.model.CustomScript
import io.github.xiaoyuto233.quotadeck.domain.repository.ScriptRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScriptRepositoryImpl @Inject constructor(
    private val customScriptDao: CustomScriptDao,
) : ScriptRepository {

    override fun observeScripts(): Flow<List<CustomScript>> =
        customScriptDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getScript(scriptId: String): CustomScript? =
        customScriptDao.getById(scriptId)?.toDomain()

    override suspend fun getAllScripts(): List<CustomScript> =
        customScriptDao.getAll().map { it.toDomain() }

    override suspend fun saveScript(script: CustomScript) {
        customScriptDao.upsert(
            CustomScriptEntity(
                id = script.id,
                name = script.name.trim(),
                description = script.description.trim(),
                scriptContent = script.scriptContent,
                defaultBaseUrl = script.defaultBaseUrl?.trim()?.takeIf { it.isNotEmpty() },
                updatedAtEpochMs = script.updatedAtEpochMs,
            ),
        )
    }

    override suspend fun deleteScript(scriptId: String) {
        customScriptDao.deleteById(scriptId)
    }

    private fun CustomScriptEntity.toDomain(): CustomScript = CustomScript(
        id = id,
        name = name,
        description = description,
        scriptContent = scriptContent,
        defaultBaseUrl = defaultBaseUrl,
        updatedAtEpochMs = updatedAtEpochMs,
    )
}
