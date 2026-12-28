package ir.jibik.app

import ir.jibik.core.finance.LedgerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceTransactionParserTest {
    @Test fun parsesPersianDigitExpense() {
        val draft = VoiceTransactionParser.parse("ثبت هزینه ۲۵۰ هزار تومان بابت ناهار")
        assertEquals(LedgerKind.EXPENSE, draft.kind)
        assertEquals("250000", draft.amount)
    }
    @Test fun parsesSpokenIncome() {
        val draft = VoiceTransactionParser.parse("درآمد یک میلیون و دویست هزار تومن")
        assertEquals(LedgerKind.INCOME, draft.kind)
        assertEquals("1200000", draft.amount)
    }
    @Test fun parsesPlainNumericTransfer() {
        val draft = VoiceTransactionParser.parse("انتقال 750000 تومان به حساب دوم")
        assertEquals(LedgerKind.TRANSFER, draft.kind)
        assertEquals("750000", draft.amount)
    }
    @Test fun doesNotInventMissingMoney() {
        val draft = VoiceTransactionParser.parse("خرید کتاب برای دفتر")
        assertEquals(LedgerKind.EXPENSE, draft.kind)
        assertNull(draft.amount)
    }
    @Test fun ignoresQuantitiesBeforeCurrency() {
        val draft = VoiceTransactionParser.parse("خرید ۳ کیلو سیب ۲۰۰ هزار تومان")
        assertEquals("200000", draft.amount)
    }
    @Test fun doesNotGuessFractionalSpokenAmounts() {
        assertNull(VoiceTransactionParser.parse("هزینه یک و نیم میلیون").amount)
    }
    @Test fun rejectsZero() {
        assertNull(VoiceTransactionParser.parse("هزینه صفر تومان").amount)
    }
    @Test fun matchesExplicitTransferAccounts() {
        val accounts = listOf("a" to "ملت", "b" to "پس انداز")
        val speech = "انتقال دویست هزار تومان از حساب ملت به حساب پس انداز"
        assertEquals("a", VoiceTransactionParser.accountId(speech, accounts, false))
        assertEquals("b", VoiceTransactionParser.accountId(speech, accounts, true))
    }
    @Test fun refusesAmbiguousAccountNames() {
        assertNull(VoiceTransactionParser.accountId("از حساب ملت", listOf("a" to "ملت", "b" to "ملت"), false))
    }
    @Test fun suggestsFoodCategory() {
        assertEquals("خوراک", VoiceTransactionParser.categorySuggestion("هزینه ناهار", false))
    }
    @Test fun parsesFinalStreamingExpenseWithPunctuation() {
        val draft = VoiceTransactionParser.parse("مبلغ ۲۰۰ هزار تومن بابت پنل پیامکی.")
        assertEquals("200000", draft.amount)
        assertEquals("پنل پیامکی", draft.note)
    }
    @Test fun parsesFinalStreamingIncomeWithPunctuation() {
        val draft = VoiceTransactionParser.parse("مبلغ ۲۵۰ هزار تومان درآمد از ربات وی‌پی‌ان.")
        assertEquals("250000", draft.amount)
        assertEquals(LedgerKind.INCOME, draft.kind)
    }
    @Test fun acceptsSentencePunctuationButNotDecimal() {
        assertEquals("200000", VoiceTransactionParser.parse("هزینه ۲۰۰ هزار تومان. بابت خرید").amount)
        assertNull(VoiceTransactionParser.parse("هزینه ۲.۵ میلیون تومان.").amount)
        assertNull(VoiceTransactionParser.parse("هزینه ۲٫۵ میلیون تومان.").amount)
    }
}
