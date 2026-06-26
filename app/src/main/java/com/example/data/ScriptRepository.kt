package com.example.data

import kotlinx.coroutines.flow.Flow

class ScriptRepository(private val scriptDao: ScriptDao) {
    val allScripts: Flow<List<Script>> = scriptDao.getAllScripts()

    fun getScriptById(id: Int): Flow<Script?> {
        return scriptDao.getScriptById(id)
    }

    suspend fun insertScript(script: Script): Long {
        return scriptDao.insertScript(script)
    }

    suspend fun deleteScriptById(id: Int) {
        scriptDao.deleteScriptById(id)
    }
}
