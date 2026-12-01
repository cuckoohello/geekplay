package com.geekplay.configuration

/** The same rules validate persisted values and describe the exported JSON Schema. */
sealed interface SettingsSchema {
    fun accepts(value: Any?): Boolean
    fun jsonSchema(): Map<String, Any>

    data object BooleanValue : SettingsSchema {
        override fun accepts(value: Any?) = value is Boolean
        override fun jsonSchema() = mapOf("type" to "boolean")
    }

    data class IntegerValue(val minimum: Int, val maximum: Int, val multipleOf: Int = 1) : SettingsSchema {
        override fun accepts(value: Any?): Boolean = value is Number &&
            value.toDouble().isFinite() && value.toDouble() == value.toLong().toDouble() &&
            value.toLong() in minimum.toLong()..maximum.toLong() && value.toLong() % multipleOf == 0L
        override fun jsonSchema(): Map<String, Any> = mapOf(
            "type" to "integer", "minimum" to minimum, "maximum" to maximum, "multipleOf" to multipleOf,
        )
    }

    data class StringValue(
        val choices: Set<String>? = null,
        val pattern: String? = null,
        val maxLength: Int = 1_024,
    ) : SettingsSchema {
        override fun accepts(value: Any?): Boolean = value is String && value.length <= maxLength &&
            (choices == null || value in choices) && (pattern == null || Regex(pattern).containsMatchIn(value))
        override fun jsonSchema(): Map<String, Any> = buildMap {
            put("type", "string")
            put("maxLength", maxLength)
            choices?.let { put("enum", it.toList()) }
            pattern?.let { put("pattern", it) }
        }
    }

    class ObjectValue(
        private val properties: Map<String, SettingsSchema>,
        private val patterns: Map<String, SettingsSchema> = emptyMap(),
    ) : SettingsSchema {
        private fun rule(key: String): SettingsSchema? = properties[key]
            ?: patterns.entries.firstOrNull { Regex(it.key).containsMatchIn(key) }?.value

        override fun accepts(value: Any?): Boolean = value is Map<*, *> && value.all { (key, item) ->
            key is String && rule(key)?.accepts(item) == true
        }

        fun compatibleValues(
            values: Map<String, *>,
            onDiscarded: (String) -> Unit = {},
        ): Map<String, Any> = buildMap {
            values.forEach { (key, value) ->
                val rule = rule(key)
                when {
                    rule is ObjectValue && value is Map<*, *> -> {
                        val stringKeys = value.entries.filter { it.key is String }
                            .associate { it.key as String to it.value }
                        put(key, rule.compatibleValues(stringKeys) { onDiscarded("$key.$it") })
                    }
                    rule?.accepts(value) == true -> put(key, requireNotNull(value))
                    else -> onDiscarded(key)
                }
            }
        }

        override fun jsonSchema(): Map<String, Any> = mapOf(
            "type" to "object",
            "properties" to properties.mapValues { it.value.jsonSchema() },
            "patternProperties" to patterns.mapValues { it.value.jsonSchema() },
            "additionalProperties" to false,
        )
    }
}

inline fun <reified T : Enum<T>> settingsEnum(): SettingsSchema =
    SettingsSchema.StringValue(choices = enumValues<T>().map { it.name }.toSet())
