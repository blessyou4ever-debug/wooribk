package com.personal.gyeongjobi.parser

import com.personal.gyeongjobi.data.ExpenseEntity
import com.personal.gyeongjobi.data.FilterConfig
import com.personal.gyeongjobi.data.RecordSource
import com.personal.gyeongjobi.data.RecordStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Only exact package IDs of supported financial institutions, not titles or display names. */
enum class AdditionalBank(val packageName: String, val displayName: String) {
    KB("com.kbstar.kbbank", "KB스타뱅킹"),
    SHINHAN("com.shinhan.sbanking", "신한 슈퍼SOL"),
    KAKAO("com.kakaobank.channel", "카카오뱅크"),
    KBANK("com.kbankwith.smartbank", "케이뱅크");

    companion object {
        fun fromPackage(packageName: String): AdditionalBank? = entries.firstOrNull {
            it.packageName == packageName
        }
    }
}

/**
 * Conservative adapter for additional banks. A pending candidate needs an explicit outgoing
 * transfer, an unambiguous named individual, and a single clear principal amount.
 * Do not fall back to the Woori parser: these apps have different layouts.
 */
object BankNotificationParser {
    private const val WON = """(?:[1-9]\d{0,2}(?:,\d{3})+|[1-9]\d*)"""
    private val transferMarkers = setOf("이체 완료", "송금 완료", "송금했어요", "이체했어요")
    private val rejection = Regex(
        """(입금|받았|취소|취소된|실패|환불|대기|예약|카드|결제|인증|광고|충전|자동이체)"""
    )
    private val personLabel = Regex("""^(?:받는\s*분|받는\s*사람|수취인|받는\s*분\s*이름)\s*[:：]\s*([가-힣]{2,4})(?:\s*님)?$""")
    private val amountLabel = Regex("""^(?:송금\s*금액|이체\s*금액|출금\s*금액)\s*[:：]\s*($WON)\s*원$""")
    private val oneLine = Regex("""^([가-힣]{2,4})님(?:에게|께)\s+($WON)\s*원을?\s+(?:송금|이체)했어요[.!]?$""")
    private val person = Regex("""^[가-힣]{2,4}$""")
    private val zone = ZoneId.of("Asia/Seoul")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    fun parse(
        bank: AdditionalBank,
        title: String,
        body: String,
        postedAtMillis: Long,
        filterConfig: FilterConfig
    ): ParseOutcome {
        if (title.length + body.length > 2_048 || postedAtMillis <= 0L) return ignored()
        val uniqueLines = (title.lineSequence() + body.lineSequence())
            .map { it.trim().replace(Regex("""[ \t\u00a0]+"""), " ") }
            .filter { it.isNotEmpty() }.distinct().toList()
        if (uniqueLines.isEmpty() || uniqueLines.any { rejection.containsMatchIn(it) }) return ignored()

        val candidates = uniqueLines.mapNotNull { oneLine.matchEntire(it) }
        // Reject mixed or repeated fields, including a valid line alongside a malformed one.
        val hasLabels = uniqueLines.any {
            it.substringBefore(':').substringBefore('：').replace(" ", "") in setOf(
                "받는분", "받는사람", "수취인", "받는분이름", "송금금액", "이체금액", "출금금액"
            )
        }
        val fields = if (candidates.size == 1 && !hasLabels) {
            candidates.single().groupValues.drop(1)
        } else if (candidates.isEmpty() && uniqueLines.any { it.removeSuffix(".") in transferMarkers }) {
            val names = uniqueLines.filter { it.startsWith("받는") || it.startsWith("수취인") }
            val amounts = uniqueLines.filter {
                it.substringBefore(':').substringBefore('：').replace(" ", "") in
                    setOf("송금금액", "이체금액", "출금금액")
            }
            val name = names.singleOrNull()?.let { personLabel.matchEntire(it)?.groupValues?.get(1) }
            val amount = amounts.singleOrNull()?.let { amountLabel.matchEntire(it)?.groupValues?.get(1) }
            if (name == null || amount == null) return ignored()
            listOf(name, amount)
        } else return ignored()

        val (name, amountText) = fields
        val value = amountText.replace(",", "").toLongOrNull() ?: return ignored()
        if (!person.matches(name) || WooriNotificationParser.NON_PERSONAL_KEYWORDS.any(name::contains) ||
            name in setOf("출금", "송금", "이체", "수취인", "내계좌", "받는분", "보낸분") ||
            AdditionalBank.entries.any { it.displayName == name } || !filterConfig.isAmountAllowed(value)
        ) return ignored()

        val postedAt = Instant.ofEpochMilli(postedAtMillis).atZone(zone)
        val date = postedAt.toLocalDate().toString()
        val time = timeFormat.format(postedAt)
        return ParseOutcome.Matched(
            ExpenseEntity(
                transactionDate = date,
                transactionTime = time,
                bankName = "수취 은행 미표기",
                recipientName = name,
                rawDescription = "${bank.displayName} 알림 · 받는 분: $name",
                amount = value,
                status = RecordStatus.PENDING,
                source = RecordSource.NOTIFICATION,
                // Do not retain the extra bank's raw push text, account digits, or balance.
                dedupKey = "bank_${bank.packageName}_${date}_${time}_${name}_$value"
            )
        )
    }

    private fun ignored() = ParseOutcome.Ignored("개인 송금 완료 정보가 명확하지 않거나 금액 조건과 다릅니다.")
}
