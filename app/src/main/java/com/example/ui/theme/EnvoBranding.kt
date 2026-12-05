package com.example.ui.theme

import java.util.Locale

/**
 * Central Envo branding helpers for model display names and file metadata formatting.
 *
 * Dynamically maps whatever backend model IDs the server configures via `.env`:
 * - Envo-V1 Flash <-> `LLM_MODEL` (fast everyday coding)
 * - Envo-V1 Pro   <-> `LLM_PLANNER_MODEL` (deep planning, architecture & complex tasks)
 */
object EnvoBranding {
    const val APP_BRAND_NAME = "Agentfone"
    const val DEFAULT_MODEL_DISPLAY = "Agentfone Flash"
    const val PRO_MODEL_DISPLAY = "Agentfone Pro"
    const val FLASH_BACKEND_DEFAULT = "gpt-6.2-sol"
    const val PRO_BACKEND_DEFAULT = "gpt-6.2-astra"

    private val FLASH_TIER_ALIASES = setOf(
        "fast",
        "flash",
        "agentfone flash",
        "agentfone-flash",
        "envo-v1 flash",
        "envo-v1-flash",
    )

    private val PRO_TIER_ALIASES = setOf(
        "planner",
        "pro",
        "agentfone pro",
        "agentfone-pro",
        "envo-v1 pro",
        "envo-v1-pro",
    )

    private val TIER_ALIASES = FLASH_TIER_ALIASES + PRO_TIER_ALIASES

    fun isProModel(
        rawModel: String?,
        fastBackend: String = "",
        plannerBackend: String = "",
    ): Boolean {
        val normalized = rawModel?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isEmpty()) return false
        if (normalized in PRO_TIER_ALIASES) return true
        if (normalized in FLASH_TIER_ALIASES) return false

        val cleanPlanner = plannerBackend.trim().lowercase(Locale.US)
        val cleanFast = fastBackend.trim().lowercase(Locale.US)
        if (cleanPlanner.isNotEmpty() && normalized == cleanPlanner && normalized != cleanFast) {
            return true
        }
        if (cleanFast.isNotEmpty() && normalized == cleanFast) {
            return false
        }

        return normalized.contains("astra") ||
            normalized.contains("reasoner") ||
            normalized.contains("-r1") ||
            normalized.endsWith("r1")
    }

    fun isFlashModel(
        rawModel: String?,
        fastBackend: String = "",
        plannerBackend: String = "",
    ): Boolean {
        val normalized = rawModel?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isEmpty()) return true
        if (normalized in FLASH_TIER_ALIASES) return true
        if (normalized in PRO_TIER_ALIASES) return false

        val cleanFast = fastBackend.trim().lowercase(Locale.US)
        val cleanPlanner = plannerBackend.trim().lowercase(Locale.US)
        if (cleanFast.isNotEmpty() && normalized == cleanFast) {
            return true
        }
        if (cleanPlanner.isNotEmpty() && normalized == cleanPlanner && normalized != cleanFast) {
            return false
        }

        return normalized.contains("sol") ||
            normalized.contains("deepseek") ||
            normalized.contains("flash")
    }

    /** True when a discovered relay model ID is already represented by the Envo-V1 Flash or Pro tier item. */
    fun isCanonicalTierModel(
        rawModel: String?,
        fastBackend: String = "",
        plannerBackend: String = "",
    ): Boolean {
        val normalized = rawModel?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isEmpty()) return false
        if (normalized in TIER_ALIASES) return true

        val cleanFast = fastBackend.trim().lowercase(Locale.US)
        val cleanPlanner = plannerBackend.trim().lowercase(Locale.US)
        if (cleanFast.isNotEmpty() || cleanPlanner.isNotEmpty()) {
            return normalized == cleanFast || normalized == cleanPlanner
        }
        return normalized.contains("gpt-6.2-sol") || normalized.contains("gpt-6.2-astra")
    }

    fun displayModelName(
        rawModel: String?,
        fastBackend: String = "",
        plannerBackend: String = "",
    ): String {
        val trimmed = rawModel?.trim().orEmpty()
        if (trimmed.isEmpty()) return DEFAULT_MODEL_DISPLAY

        val normalized = trimmed.lowercase(Locale.US)
        if (normalized in PRO_TIER_ALIASES) return PRO_MODEL_DISPLAY
        if (normalized in FLASH_TIER_ALIASES) return DEFAULT_MODEL_DISPLAY

        val cleanFast = fastBackend.trim()
        val cleanPlanner = plannerBackend.trim()
        if (cleanPlanner.isNotEmpty() &&
            trimmed.equals(cleanPlanner, ignoreCase = true) &&
            !trimmed.equals(cleanFast, ignoreCase = true)
        ) {
            return PRO_MODEL_DISPLAY
        }
        if (cleanFast.isNotEmpty() && trimmed.equals(cleanFast, ignoreCase = true)) {
            return DEFAULT_MODEL_DISPLAY
        }

        if (cleanFast.isEmpty() && cleanPlanner.isEmpty()) {
            if (isProModel(trimmed)) return PRO_MODEL_DISPLAY
            if (isFlashModel(trimmed)) return DEFAULT_MODEL_DISPLAY
        }

        val shortName = trimmed.substringAfterLast('/').trim()
        return shortName.ifEmpty { DEFAULT_MODEL_DISPLAY }
    }

    /**
     * Resolves a tier key ("fast" / "planner") or display alias to the concrete backend model ID
     * reported by the server's `/health` (`LLM_MODEL` / `LLM_PLANNER_MODEL`), trusting whatever
     * custom models the user configured in `.env`.
     */
    fun resolveConcreteModelId(
        tierOrModel: String,
        fastBackend: String = "",
        plannerBackend: String = "",
        availableModels: List<String> = emptyList(),
    ): String {
        val trimmed = tierOrModel.trim()
        val normalized = trimmed.lowercase(Locale.US)
        val cleanFast = fastBackend.trim()
        val cleanPlanner = plannerBackend.trim()

        if (normalized.isEmpty()) {
            return cleanFast.takeIf { it.isNotBlank() && it.lowercase(Locale.US) !in TIER_ALIASES }
                ?: FLASH_BACKEND_DEFAULT
        }

        if (normalized in PRO_TIER_ALIASES) {
            if (cleanPlanner.isNotBlank() && cleanPlanner.lowercase(Locale.US) !in TIER_ALIASES) {
                return cleanPlanner
            }
            val discoveredPro = availableModels.firstOrNull {
                val low = it.trim().lowercase(Locale.US)
                low.isNotEmpty() &&
                    low !in TIER_ALIASES &&
                    (low != cleanFast.lowercase(Locale.US) || availableModels.size == 1) &&
                    (low.contains("astra") || low.contains("pro") || low.contains("reasoner") || low.contains("-r1"))
            }
            return discoveredPro?.trim()?.ifBlank { PRO_BACKEND_DEFAULT }
                ?: cleanFast.takeIf { it.isNotBlank() && it.lowercase(Locale.US) !in TIER_ALIASES }
                ?: PRO_BACKEND_DEFAULT
        }

        if (normalized in FLASH_TIER_ALIASES) {
            if (cleanFast.isNotBlank() && cleanFast.lowercase(Locale.US) !in TIER_ALIASES) {
                return cleanFast
            }
            val discoveredFast = availableModels.firstOrNull {
                val low = it.trim().lowercase(Locale.US)
                low.isNotEmpty() &&
                    low !in TIER_ALIASES &&
                    (low.contains("flash") || low.contains("sol") || low.contains("deepseek"))
            }
            return discoveredFast?.trim()?.ifBlank { FLASH_BACKEND_DEFAULT } ?: FLASH_BACKEND_DEFAULT
        }

        // Already a concrete model ID selected directly from the relay or server event.
        return trimmed
    }

    fun tierSubtitle(tierKey: String, resolvedBackendModel: String = ""): String {
        val rawBackend = resolvedBackendModel.substringAfterLast('/').trim()
        val isProTier = tierKey.equals("planner", ignoreCase = true) ||
            tierKey.equals("pro", ignoreCase = true) ||
            tierKey.trim().lowercase(Locale.US) in PRO_TIER_ALIASES
        val cleanBackend = rawBackend.takeIf {
            it.isNotBlank() && it.lowercase(Locale.US) !in TIER_ALIASES
        }
        return if (isProTier) {
            if (cleanBackend != null) {
                "Powered by $cleanBackend · Deep planning & complex tasks"
            } else {
                "Server planner model · Deep planning & complex tasks"
            }
        } else {
            if (cleanBackend != null) {
                "Powered by $cleanBackend · Fast everyday coding"
            } else {
                "Server fast model · Fast everyday coding"
            }
        }
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
            else -> String.format(Locale.US, "%.2f MB", bytes / mb)
        }
    }
}
