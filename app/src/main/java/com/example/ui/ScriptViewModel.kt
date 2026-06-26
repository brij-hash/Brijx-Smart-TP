package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.Script
import com.example.data.ScriptRepository
import com.example.util.TextExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ScriptViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: ScriptRepository
    val scripts: StateFlow<List<Script>>

    // UI state for editor/creator
    private val _currentEditingScript = MutableStateFlow<Script?>(null)
    val currentEditingScript: StateFlow<Script?> = _currentEditingScript.asStateFlow()

    private val _isEditorOpen = MutableStateFlow(false)
    val isEditorOpen: StateFlow<Boolean> = _isEditorOpen.asStateFlow()

    private val _isExtractingText = MutableStateFlow(false)
    val isExtractingText: StateFlow<Boolean> = _isExtractingText.asStateFlow()

    private val _extractionError = MutableStateFlow<String?>(null)
    val extractionError: StateFlow<String?> = _extractionError.asStateFlow()

    init {
        val database = AppDatabase.getDatabase(application)
        repository = ScriptRepository(database.scriptDao())
        scripts = repository.allScripts.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )
    }

    fun openCreator() {
        _currentEditingScript.value = Script(title = "", content = "")
        _isEditorOpen.value = true
        _extractionError.value = null
    }

    fun openEditor(script: Script) {
        _currentEditingScript.value = script
        _isEditorOpen.value = true
        _extractionError.value = null
    }

    fun closeEditor() {
        _currentEditingScript.value = null
        _isEditorOpen.value = false
        _extractionError.value = null
    }

    fun updateCurrentTitle(title: String) {
        val current = _currentEditingScript.value ?: return
        _currentEditingScript.value = current.copy(title = title)
    }

    fun updateCurrentContent(content: String) {
        val current = _currentEditingScript.value ?: return
        _currentEditingScript.value = current.copy(content = content)
    }

    fun saveScript() {
        val current = _currentEditingScript.value ?: return
        if (current.title.isBlank() || current.content.isBlank()) return

        viewModelScope.launch(Dispatchers.IO) {
            repository.insertScript(
                current.copy(
                    title = current.title.trim(),
                    content = current.content.trim(),
                    lastModified = System.currentTimeMillis()
                )
            )
            launch(Dispatchers.Main) {
                closeEditor()
            }
        }
    }

    fun deleteScript(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteScriptById(id)
        }
    }

    fun importFile(context: Context, uri: Uri) {
        _isExtractingText.value = true
        _extractionError.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val text = TextExtractor.extractText(context, uri)
            launch(Dispatchers.Main) {
                _isExtractingText.value = false
                val current = _currentEditingScript.value
                if (current != null) {
                    if (text.startsWith("Error") || text.startsWith("Failed")) {
                        _extractionError.value = text
                    } else {
                        // Extract title from filename if possible
                        val path = uri.path ?: ""
                        val calculatedTitle = if (current.title.isBlank() && path.isNotEmpty()) {
                            path.substringAfterLast("/").substringBeforeLast(".")
                        } else {
                            current.title
                        }
                        _currentEditingScript.value = current.copy(
                            title = calculatedTitle,
                            content = text
                        )
                    }
                }
            }
        }
    }
}
