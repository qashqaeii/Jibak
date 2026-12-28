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
        val text = clean(transcript).trim().trimEnd('.', '!', '؟', '،', '؛', '…')
        val kind = when {
            Regex("انتقال|جابه جایی|جابجایی").containsMatchIn(text) -> LedgerKind.TRANSFER
            Regex("درآمد|حقوق|دریافتی|واریز").containsMatchIn(text) -> LedgerKind.INCOME
            Regex("هزینه|خرج|خرید|پرداخت").containsMatchIn(text) -> LedgerKind.EXPENSE
            else -> null
        }
        val amount = extractAmount(text)?.takeIf { it > 0L }?.toString()
        val note = Regex("(?:بابت|برای)\\s+(.+)").find(text)?.groupValues?.get(1) ?: transcript.trim()
        return VoiceTransactionDraft(kind, amount, note.take(180))
    }

    /** Match only explicitly named accounts, never guess from a partial name. */
    fun accountId(transcript: String, accounts: List<Pair<String, String>>, destination: Boolean): String? {
        val text = clean(transcript)
        val prefix = if (destination) "(?:به|داخل|در)" else "(?:از)"
        val matches = accounts.filter { (_, title) ->
            val name = clean(title).trim()
            name.isNotEmpty() && Regex("(?:^|\\s)$prefix\\s+(?:حساب\\s+)?"+Regex.escape(name)+"(?=$|\\s|[،,.])").containsMatchIn(text)
        }
        return matches.singleOrNull()?.first
    }

    fun categorySuggestion(transcript: String, income: Boolean): String? {
        val text = clean(transcript)
        if (income) return if (Regex("حقوق|دستمزد").containsMatchIn(text)) "حقوق و دستمزد" else null
        return when {
            Regex("فراز|اسمس|پیامک|اشتراک|اینترنت").containsMatchIn(text) -> "قبوض و ارتباطات"
            Regex("تاکسی|بنزین|اسنپ|اتوبوس|مترو").containsMatchIn(text) -> "حمل‌ونقل"
            Regex("ناهار|شام|رستوران|میوه|صبحانه|سوپرمارکت").containsMatchIn(text) -> "خوراک"
            Regex("دارو|پزشک|درمان").containsMatchIn(text) -> "سلامت"
            else -> null
        }
    }

    private fun extractAmount(text: String): Long? {
        if (Regex("(?:نیم|ممیز|منفی|اعشار)|[0-9۰-۹٠-٩][.٫][0-9۰-۹٠-٩]").containsMatchIn(text)) return null
        val tokens = Regex("[0-9۰-۹٠-٩][0-9۰-۹٠-٩,٬]*|[آ-ی]+")
            .findAll(text).map { it.value }.toList()
        var fallback: Long? = null
        for (start in tokens.indices) {
            val first = tokens[start]
            if (first !in small && first.firstOrNull()?.isDigit() != true) continue
            var total = 0L
            var group = 0L
            var hasNumber = false
            var hasScale = false
            var lastScale = Long.MAX_VALUE
            for (i in start until tokens.size) {
                val token = tokens[i]
                if (token == "و" && hasNumber) continue
                val number = if (token.firstOrNull()?.isDigit() == true)
                    parseTomanDraft(token) else small[token]
                when {
                    number != null -> {
                        group = runCatching { Math.addExact(group, number) }.getOrNull() ?: break
                        hasNumber = true
                    }
                    token in scales && hasNumber && scales.getValue(token) < lastScale -> {
                        val scale = scales.getValue(token)
                        total = runCatching {
                            Math.addExact(total, Math.multiplyExact(group, scale))
                        }.getOrNull() ?: break
                        group = 0L
                        hasScale = true
                        lastScale = scale
                    }
                    token in setOf("تومان", "تومن", "تومانی", "ریال") && hasNumber -> {
                        val value = runCatching { Math.addExact(total, group) }.getOrNull()
                        return if (token == "ریال") value?.div(10) else value
                    }
                    else -> break
                }
            }
            val candidate = runCatching { Math.addExact(total, group) }.getOrNull()
            // Prefer amounts with a currency label. Without one, only infer values
            // containing a magnitude word or a large explicit numeric amount.
            // Never mistake «۳ کیلو» or «۲ عدد» for a transaction amount.
            if (candidate != null && candidate > 0L &&
                (hasScale || (first.firstOrNull()?.isDigit() == true && candidate >= 1_000L))
            ) {
                fallback = fallback ?: candidate
            }
        }
        return fallback
    }

}
