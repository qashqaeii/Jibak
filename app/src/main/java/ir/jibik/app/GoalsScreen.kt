package ir.jibik.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jibik.core.finance.Account
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

private fun goalMoney(amount: Long): String = formatToman(amount)

/** Real balances, not a fabricated savings counter. */
@Composable
internal fun GoalsScreen(
    goals: List<SavingsGoalEntity>,
    accounts: List<Account>,
    balances: Map<String, Long>,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onAi: () -> Unit,
    onTransferTo: (String) -> Unit,
    envelopes: List<MoneyEnvelope>, store: LocalLedgerStore,
    onEnvelopesChanged: (List<MoneyEnvelope>) -> Unit,
) {
    val eligible = accounts.any { a ->
        a.id != "wallet" && goals.none { it.accountId == a.id } && envelopes.none { it.accountId == a.id }
    }
    val achieved = goals.count {
        (balances[it.accountId] ?: 0L) >= it.targetToman
    }
    Column(
        Modifier.fillMaxSize().liquidBackdrop()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        JibikPageHeader(
            title = "پس‌انداز و پاکت‌های مالی",
            subtitle = "برای آینده، قدم‌های کوچک اما واقعی",
            onBack = onBack,
        )
        JibikHero(Modifier.fillMaxWidth(), illustration = JiboArtwork.GOALS) {
            Text(
                "مسیر پس‌انداز", color = Color(0xFFDCF3EA), fontSize = 13.sp,
            )
            Text(
                "${goals.size + envelopes.size} هدف و پاکت مالی",
                color = Color.White, fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                if (goals.isEmpty()) "اولین قدم رو امروز بردار."
                else "${achieved} هدف به مقصد رسیده.",
                color = Color(0xFFE1F4EC), fontSize = 12.sp,
            )
        }
        MoneyEnvelopesSection(store, envelopes, goals, accounts, balances, onEnvelopesChanged)
        JibikSectionTitle("هدف‌های حساب اختصاصی", "اختیاری · برای حساب پس‌انداز جداگانه")
        if (goals.isEmpty()) {
            JibikStatePanel(
                title = "اولین هدف پس‌اندازت رو بساز",
                description = if (eligible)
                    "حساب پس‌انداز آماده است؛ مبلغ و نام هدفت رو مشخص کن."
                else
                    "ابتدا در بخش حساب‌ها یک حساب پس‌انداز جدا بساز؛ بعد برای آن هدف تعیین کن.",
                actionLabel = if (eligible) "＋ ساخت اولین هدف" else "رفتن به حساب‌ها",
                onAction = if (eligible) onAdd else onBack,
            )
        } else {
            LiquidGlassButton(
                text = "＋ ساخت هدف جدید",
                onClick = onAdd,
                enabled = eligible,
                tone = GlassTone.HONEY,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!eligible) {
                JibikFormHint(
                    "برای هدف تازه، ابتدا یک حساب پس‌انداز دیگر در بخش حساب‌ها بساز.",
                )
            }
            JibikSectionTitle(
                "برنامه‌های مالی من",
                "پیشرفت بر پایه موجودی واقعی حساب‌ها",
            )
        }
        goals.forEach { goal ->
            val balance = (balances[goal.accountId] ?: 0L).coerceAtLeast(0L)
            val fraction = (balance.toDouble() / goal.targetToman.toDouble())
                .toFloat().coerceIn(0f, 1f)
            val accountName = accounts.firstOrNull { it.id == goal.accountId }?.title
                ?: "حساب نامشخص"
            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                tone = GlassTone.CRYSTAL,
            ) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            goal.title, color = JibikStyle.ink,
                            fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.weight(1f), maxLines = 2,
                            lineHeight = 23.sp,
                            overflow = TextOverflow.Ellipsis,
                        )
                        JibikStatusText(
                            text = if (fraction >= 1f) "هدف تکمیل شد" else "در حال پیشرفت",
                            color = if (fraction >= 1f) JibikStyle.forest
                                else JibikStyle.warningText,
                        )
                    }
                    Text(
                        "حساب: $accountName",
                        color = JibikStyle.muted, fontSize = 12.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    JibikFinancialDetail(
                        label = "پس‌انداز فعلی",
                        value = goalMoney(balance),
                        emphasis = true,
                        valueColor = JibikStyle.forest,
                    )
                    JibikProgressTrack(
                        progress = fraction,
                        color = if (fraction >= 1f) JibikStyle.forest else JibikStyle.orange,
                        trackColor = JibikStyle.cream,
                    )
                    JibikFinancialDetail(
                        label = "مبلغ هدف",
                        value = goalMoney(goal.targetToman),
                    )
                    Text(
                        "پیشرفت تا امروز: " + (fraction * 100).toInt() + "٪",
                        fontSize = 12.sp, color = JibikStyle.forest,
                        fontWeight = FontWeight.Bold,
                    )
                    LiquidGlassButton(
                        text = if (fraction >= 1f) "انتقال پول به این حساب"
                            else "افزودن پول به هدف",
                        onClick = { onTransferTo(goal.accountId) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = accounts.any { it.id != goal.accountId },
                        tone = GlassTone.HONEY,
                    )
                }
            }
        }
        JibikSectionTitle(
            title = "راهنمای پس‌انداز",
            subtitle = "پیشنهادهای جیبو، بعد از اطلاعات و اهداف خودت",
        )
        LiquidGlassCard(onClick = onAi, tone = GlassTone.CRYSTAL) {
            Text("✦ جیبو و ایده‌های پس‌انداز", color = JibikStyle.forest,
                fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("راهنمایی مالی، بدون جابه‌جایی پول",
                color = JibikStyle.muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun NewGoalDialog(
    accounts: List<Account>,
    goals: List<SavingsGoalEntity>,
    onDismiss: () -> Unit,
    onSave: (SavingsGoalEntity) -> Unit,
    isSaving: Boolean = false,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf("") }
    val eligible = accounts.filter { account ->
        account.id != "wallet" && goals.none { it.accountId == account.id }
    }
    val targetAmount = parseTomanDraft(target)
    val valid = !isSaving && title.trim().isNotBlank() && title.length <= 60 &&
        targetAmount != null && targetAmount > 0L &&
        eligible.any { it.id == accountId }

    JibikModalDialog(
        properties = JibikWideDialogProperties,
        modifier = Modifier.jibikDialogSurface(),
        onDismissRequest = { if (!isSaving) onDismiss() },
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(26.dp),
        title = {
            JibikDialogHeading("هدف مالی جدید", "پس‌انداز با مسیر مشخص")
        },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                JibikFormHint(
                    "هر هدف به یک حساب اختصاصی وصل می‌شه؛ " +
                        "پس‌انداز رو دوبار حساب نمی‌کنیم.",
                )
                TinyAsrVoiceInput(enabled = !isSaving, hint = "نام هدف را بگو") { title = it.take(60) }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(60) },
                    label = { Text("نام هدف") },
                    placeholder = { Text("مثلاً سفر خانوادگی") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(15.dp),
                    enabled = !isSaving,
                )
                JibikTomanField(
                    value = target,
                    onValueChange = { target = it },
                    label = "مبلغ هدف",
                    enabled = !isSaving,
                )
                JibikAccountChoice(
                    title = "حساب پس‌انداز",
                    accounts = eligible,
                    selectedId = accountId,
                    onSelect = { accountId = it },
                    enabled = !isSaving,
                    emptyHint = "ابتدا یک حساب پس‌انداز جدا بساز.",
                )
                if (eligible.isNotEmpty() && accountId.isBlank()) {
                    JibikFormHint("حساب مربوط به هدف رو انتخاب کن.", isWarning = true)
                }
            }
        },
        confirmButton = {
            LiquidGlassButton(
                text = if (isSaving) "در حال ذخیره..." else "ساخت هدف",
                enabled = valid,
                tone = GlassTone.EMERALD,
                onClick = {
                    val amount = targetAmount ?: return@LiquidGlassButton
                    onSave(
                        SavingsGoalEntity(
                            id = UUID.randomUUID().toString(),
                            title = title.trim(),
                            targetToman = amount,
                            accountId = accountId,
                            createdAtMillis = System.currentTimeMillis(),
                        )
                    )
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text("انصراف")
            }
        },
    )
}
