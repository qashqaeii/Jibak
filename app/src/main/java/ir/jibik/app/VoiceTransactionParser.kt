package ir.jibik.app

import ir.jibik.core.finance.LedgerKind

internal data class VoiceTransactionDraft(
    val kind: LedgerKind?,
    val amount: String?,
    val note: String,
)

/** Conservative Persian finance extraction: the user must confirm the resulting form. */
internal object VoiceTransactionParser {
    private val small = mapOf(
        "صفر" to 0L, "یک" to 1L, "یه" to 1L, "دو" to 2L, "سه" to 3L, "چهار" to 4L,
        "پنج" to 5L, "شش" to 6L, "شیش" to 6L, "هفت" to 7L, "هشت" to 8L,
        "نه" to 9L, "ده" to 10L, "یازده" to 11L, "دوازده" to 12L,
        "سیزده" to 13L, "چهارده" to 14L, "پانزده" to 15L, "شانزده" to 16L,
        "هفده" to 17L, "هجده" to 18L, "نوزده" to 19L, "بیست" to 20L,
        "سی" to 30L, "چهل" to 40L, "پنجاه" to 50L, "شصت" to 60L,
        "هفتاد" to 70L, "هشتاد" to 80L, "نود" to 90L,
        "صد" to 100L, "یکصد" to 100L, "دویست" to 200L, "سیصد" to 300L,
        "چهارصد" to 400L, "پانصد" to 500L, "ششصد" to 600L,
        "هفتصد" to 700L, "هشتصد" to 800L, "نهصد" to 900L,
    )
    private val scales = mapOf("هزار" to 1_000L, "میلیون" to 1_000_000L, "میلیارد" to 1_000_000_000L)
    private fun clean(value: String) = value.replace('ي', 'ی').replace('ك', 'ک')
        .replace('‌', ' ').lowercase()

    fun parse(transcript: String): VoiceTransactionDraft {
        val text = clean(transcript).trim()
        val kind = when {
            Regex("درآمد|حقوق|دریافتی|واریز").containsMatchIn(text) -> LedgerKind.INCOME
            Regex("انتقال|جابه جایی|جابجایی").containsMatchIn(text) -> LedgerKind.TRANSFER
            Regex("هزینه|خرج|خرید|پرداخت").containsMatchIn(text) -> LedgerKind.EXPENSE
            else -> null
        }
        val amount = extractAmount(text)?.takeIf { it > 0L }?.toString()
        return VoiceTransactionDraft(kind, amount, transcript.trim().take(180))
    }

    private fun extractAmount(text: String): Long? {
        val tokens = Regex("[0-9۰-۹٠-٩][0-9۰-۹٠-٩,٬]*|[آ-ی]+")
            .findAll(text).map { it.value }.toList()
        for (start in tokens.indices) {
            if (tokens[start] !in small && tokens[start] !in scales &&
                !tokens[start].first().isDigit() && tokens[start].first() !in '۰'..'۹') continue
            var total = 0L
            var group = 0L
            var hasNumber = false
            var lastScale = Long.MAX_VALUE
            for (i in start until tokens.size) {
                val token = tokens[i]
                if (token == "و" && hasNumber) continue
                val numeric = if (token.first().isDigit() || token.first() in '۰'..'۹' ||
                    token.first() in '٠'..'٩') parseTomanDraft(token) else small[token]
                when {
                    numeric != null -> {
                        group = runCatching { Math.addExact(group, numeric) }.getOrNull() ?: break
                        hasNumber = true
                    }
                    token in scales && hasNumber && scales.getValue(token) < lastScale -> {
                        val scale = scales.getValue(token)
                        total = runCatching { Math.addExact(total, Math.multiplyExact(group, scale)) }.getOrNull() ?: break
                        group = 0L
                        lastScale = scale
                    }
                    token in setOf("تومان", "تومن", "تومانی", "ریال") -> {
                        if (hasNumber) {
                            val value = runCatching { Math.addExact(total, group) }.getOrNull()
                            return if (token == "ریال") value?.div(10) else value
                        }
                        break
                    }
                    else -> break
                }
                if (hasNumber) {
                    val candidate = runCatching { Math.addExact(total, group) }.getOrNull()
                    // The next token may still specify a scale, so retain this as fallback.
                    if (i + 1 >= tokens.size || (tokens[i + 1] != "و" &&
                        tokens[i + 1] !in small && tokens[i + 1] !in scales)) {
                        if (candidate != null && candidate > 0L) return candidate
                    }
                }
            }
        }
        return null
    }
}
