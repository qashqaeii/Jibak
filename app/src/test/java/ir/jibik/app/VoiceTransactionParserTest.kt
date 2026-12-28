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
}
