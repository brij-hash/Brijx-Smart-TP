package com.example.util

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

object TextExtractor {

    fun extractText(context: Context, uri: Uri): String {
        val contentResolver = context.contentResolver
        val mimeType = contentResolver.getType(uri) ?: ""
        val fileName = uri.lastPathSegment ?: ""

        return try {
            val inputStream = contentResolver.openInputStream(uri) ?: return "Error opening file"
            if (mimeType.contains("pdf", ignoreCase = true) || fileName.endsWith(".pdf", ignoreCase = true)) {
                extractTextFromPdf(inputStream)
            } else {
                extractTextFromTxt(inputStream)
            }
        } catch (e: Exception) {
            "Error reading file: ${e.localizedMessage}"
        }
    }

    private fun extractTextFromTxt(inputStream: InputStream): String {
        val reader = BufferedReader(InputStreamReader(inputStream))
        val sb = StringBuilder()
        var line: String? = reader.readLine()
        while (line != null) {
            sb.append(line).append("\n")
            line = reader.readLine()
        }
        inputStream.close()
        return sb.toString().trim()
    }

    private fun extractTextFromPdf(inputStream: InputStream): String {
        return try {
            val bytes = inputStream.readBytes()
            inputStream.close()
            val content = String(bytes, Charsets.ISO_8859_1) // Preserves raw characters safely

            val sb = StringBuilder()
            // Locate BT (Begin Text) and ET (End Text) tags
            val btEtRegex = "BT\\b([\\s\\S]*?)\\bET".toRegex()
            val matches = btEtRegex.findAll(content)

            for (match in matches) {
                val block = match.groupValues[1]
                // Within BT/ET blocks, extract strings enclosed in parentheses ( )
                val tjRegex = "\\((.*?)\\)".toRegex()
                tjRegex.findAll(block).forEach { tjMatch ->
                    val text = tjMatch.groupValues[1]
                    // Replace escaped parentheses and print characters
                    val unescaped = text
                        .replace("\\(", "(")
                        .replace("\\)", ")")
                        .replace("\\r", "\n")
                    sb.append(unescaped)
                }
                sb.append("\n")
            }

            // Fallback for simple PDF exports
            if (sb.trim().isEmpty()) {
                val simpleRegex = "\\(([^\\(\\)]+)\\)".toRegex()
                val allMatches = simpleRegex.findAll(content)
                for (m in allMatches) {
                    val text = m.groupValues[1]
                    if (text.length > 3 && text.any { it.isLetter() }) {
                        sb.append(text).append(" ")
                    }
                }
            }

            val result = sb.toString()
                .replace(Regex("[\r\t]"), " ")
                .replace(Regex("\\s+"), " ") // normalize spacing
                .trim()

            if (result.isNotEmpty()) {
                result
            } else {
                "PDF structure not supported. Please copy and paste script text directly, or import a .txt file."
            }
        } catch (e: Exception) {
            "Failed to parse PDF text: ${e.localizedMessage}"
        }
    }
}
