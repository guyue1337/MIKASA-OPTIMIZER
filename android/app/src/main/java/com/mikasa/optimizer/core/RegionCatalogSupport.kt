package com.mikasa.optimizer.core

import java.util.Locale

data class RegionOptionItem(
    val key: String,
    val name: String,
    val flag: String,
)

object RegionCatalogSupport {
    val defaultPreferredKeys: List<String> =
        listOf("hk", "tw", "jp", "sg", "kr", "fr", "us")

    private val fallbackLabels: Map<String, String> = mapOf(
        "hk" to "香港",
        "tw" to "台湾",
        "jp" to "日本",
        "sg" to "新加坡",
        "kr" to "韩国",
        "fr" to "法国",
        "us" to "美国",
    )

    fun parse(lines: List<String>): List<RegionOptionItem> =
        lines.mapNotNull { line ->
            val parts = line.split('|', limit = 3)
            if (parts.size < 2) return@mapNotNull null
            val key = parts[0].trim().lowercase(Locale.US)
            val name = parts[1].trim()
            if (key.isEmpty() || name.isEmpty()) return@mapNotNull null
            RegionOptionItem(
                key = key,
                name = name,
                flag = parts.getOrNull(2)?.trim().orEmpty().ifEmpty { "🌐" },
            )
        }

    fun label(entries: List<RegionOptionItem>, key: String): String {
        val normalized = key.trim().lowercase(Locale.US)
        return when (normalized) {
            "all" -> "全部地区"
            "global" -> "全球其他地区"
            "unknown", "" -> "未知地区"
            else -> entries.firstOrNull { it.key == normalized }?.name
                ?: fallbackLabels[normalized]
                ?: "未知地区"
        }
    }

    fun sortPosition(entries: List<RegionOptionItem>, key: String): Int {
        val normalized = key.trim().lowercase(Locale.US)
        val index = entries.indexOfFirst { it.key == normalized }
        if (index >= 0) return index
        val fallbackIndex = defaultPreferredKeys.indexOf(normalized)
        val knownCount = if (entries.isEmpty()) defaultPreferredKeys.size else entries.size
        if (fallbackIndex >= 0 && entries.isEmpty()) return fallbackIndex
        return when (normalized) {
            "global" -> knownCount
            "unknown", "" -> knownCount + 1
            else -> knownCount + 2
        }
    }
}
