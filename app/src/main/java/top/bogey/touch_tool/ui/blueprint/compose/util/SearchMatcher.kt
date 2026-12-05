package top.bogey.touch_tool.ui.blueprint.compose.util

object SearchMatcher {

    fun find(text: String, query: String, caseSensitive: Boolean, regex: Boolean): IntRange? {
        if (query.isEmpty() || text.isEmpty()) return null
        if (regex) {
            val pattern = runCatching {
                Regex(query, if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
            }.getOrNull() ?: return null
            return pattern.find(text)?.range
        }
        val index = text.indexOf(query, ignoreCase = !caseSensitive)
        return if (index >= 0) index until index + query.length else null
    }

    fun matches(text: String, query: String, caseSensitive: Boolean, regex: Boolean): Boolean =
        find(text, query, caseSensitive, regex) != null
}
