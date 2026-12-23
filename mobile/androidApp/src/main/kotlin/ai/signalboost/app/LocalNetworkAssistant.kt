package ai.signalboost.app

import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.diagnostics.DeterministicFallbackExplainer
import ai.signalboost.history.StoredSessionRecord
import java.util.Locale

data class AssistantMessage(
    val isUser: Boolean,
    val text: String,
    val citations: String? = null
)

/**
 * Evidence-grounded local AI Network Doctor assistant.
 * Strictly obeys SignalDoc/10_AI_DIAGNOSTICS_SPEC.md:
 *  - Never fabricates metrics or evidence IDs.
 *  - Cites real measured values, findings, and unknowns from the latest session or live snapshot.
 *  - Discloses uncertainty and recommends verifiable retest steps.
 */
object LocalNetworkAssistant {

    fun initialGreeting(
        record: StoredSessionRecord?,
        snapshot: NetworkSnapshot,
        locale: LocaleCode
    ): AssistantMessage {
        val report = record?.session?.report
        if (report == null) {
            val text = when (locale) {
                LocaleCode.UZ -> "Hozircha saqlangan diagnostika sessiyasi yo'q. Joriy tarmoq: ${snapshot.transport.name} (Internet tasdiqlangan: ${yesNo(snapshot.internetValidated, locale)}). Aniq dalillarga asoslangan tahlil uchun avval diagnostikani ishga tushiring."
                LocaleCode.RU -> "Сохранённых сессий диагностики пока нет. Текущая сеть: ${snapshot.transport.name} (Интернет подтверждён: ${yesNo(snapshot.internetValidated, locale)}). Запустите диагностику, чтобы получить анализ на основе измерений."
                LocaleCode.EN -> "No diagnostic session recorded yet. Current network: ${snapshot.transport.name} (Internet validated: ${yesNo(snapshot.internetValidated, locale)}). Run a diagnosis first for evidence-grounded analysis."
            }
            return AssistantMessage(isUser = false, text = text)
        }

        val exp = DeterministicFallbackExplainer.build(report, locale)
        val cites = "Confidence: ${report.confidence.name} • ${report.overallStatus.name} • ${report.componentScores.dataCompleteness}%"
        return AssistantMessage(
            isUser = false,
            text = "${exp.headline}\n${exp.plainLanguageSummary}",
            citations = cites
        )
    }

    fun reply(
        question: String,
        record: StoredSessionRecord?,
        snapshot: NetworkSnapshot,
        locale: LocaleCode
    ): AssistantMessage {
        val q = question.lowercase(Locale.ROOT)
        val report = record?.session?.report
        val perf = record?.session?.measurements?.lastOrNull()
        val snap = record?.session?.snapshots?.lastOrNull() ?: snapshot

        val dl = perf?.downloadBps?.let { String.format(Locale.US, "%.2f Mbps", it / 1_000_000.0) }
        val ul = perf?.uploadBps?.let { String.format(Locale.US, "%.2f Mbps", it / 1_000_000.0) }
        val rtt = perf?.latencyMs?.let { String.format(Locale.US, "%.0f ms", it) }
        val dns = perf?.dnsDurationMs?.let { String.format(Locale.US, "%.0f ms", it) }
        val sig = snap.metrics.firstOrNull {
            it.code in setOf("NR_SS_RSRP", "LTE_RSRP", "WIFI_RSSI") && it.numericValue != null
        }?.let { "${it.code}: ${it.numericValue!!.toInt()} ${it.unit.orEmpty()}" }

        val evidenceList = report?.findings?.flatMap { it.evidenceRefs }?.distinct()?.take(4)?.joinToString(", ")

        // 1. Signal / radio metrics explanation
        if (q.contains("signal") || q.contains("rsrp") || q.contains("rssi") || q.contains("radio") || q.contains("сигнал")) {
            val measured = sig ?: when (locale) {
                LocaleCode.UZ -> "mavjud emas (OS/ruxsat cheklovi)"
                LocaleCode.RU -> "недоступно (ограничение ОС/разрешений)"
                LocaleCode.EN -> "unavailable (OS/permission limit)"
            }
            val text = when (locale) {
                LocaleCode.UZ -> "Joriy transport: ${snap.transport.name}, radio: ${snap.radioTechnology?.name ?: "Noma'lum"}, signal: $measured. Radio kuchi yaxshi bo'lsa ham, server yoki marshrut kechikishi internet tezligini pasaytirishi mumkin."
                LocaleCode.RU -> "Текущий транспорт: ${snap.transport.name}, радио: ${snap.radioTechnology?.name ?: "Неизвестно"}, сигнал: $measured. Даже при хорошем сигнале задержка маршрута или сервера может снижать скорость."
                LocaleCode.EN -> "Active transport: ${snap.transport.name}, radio: ${snap.radioTechnology?.name ?: "Unknown"}, signal: $measured. Strong radio signal alone does not guarantee fast throughput if upstream latency or server load is high."
            }
            return AssistantMessage(
                isUser = false,
                text = text,
                citations = "Transport=${snap.transport.name} • Signal=${sig ?: "N/A"}"
            )
        }

        // 2. Latency / ping / jitter
        if (q.contains("latency") || q.contains("ping") || q.contains("kechik") || q.contains("задерж") || q.contains("пинг")) {
            val text = when (locale) {
                LocaleCode.UZ -> "O'lchangan kechikish (RTT): ${rtt ?: "o'lchanmagan"}, DNS: ${dns ?: "o'lchanmagan"}. Kechikishni kamaytirish uchun Wi-Fi routerga yaqinroq joyda yoki boshqa test serverida qayta tekshirib ko'ring."
                LocaleCode.RU -> "Измеренная задержка (RTT): ${rtt ?: "не измерено"}, DNS: ${dns ?: "не измерено"}. Чтобы снизить задержку, проверьте соединение ближе к роутеру или повторите тест на другом сервере."
                LocaleCode.EN -> "Measured RTT: ${rtt ?: "not measured"}, DNS: ${dns ?: "not measured"}. To isolate latency, retest closer to your Wi-Fi router or compare against a second measurement endpoint."
            }
            return AssistantMessage(
                isUser = false,
                text = text,
                citations = "RTT=${rtt ?: "N/A"} • DNS=${dns ?: "N/A"}"
            )
        }

        // 3. Unknowns / uncertainty
        if (q.contains("unknown") || q.contains("cannot") || q.contains("noma'lum") || q.contains("неизвест")) {
            val unknowns = report?.unknowns?.takeIf { it.isNotEmpty() }?.joinToString("; ")
            val text = when (locale) {
                LocaleCode.UZ -> if (unknowns != null) {
                    "Ushbu test quyidagilarni tasdiqlay olmaydi: $unknowns. Mavjud bo'lmagan metrikalar hech qachon 0 bilan almashtirilmaydi."
                } else {
                    "Qurilma va tarmoq cheklovlari sababli operator ichki yuklamasi yoki yashirin marshrut muammolarini bitta test bilan aniq tasdiqlab bo'lmaydi."
                }
                LocaleCode.RU -> if (unknowns != null) {
                    "Этот тест не может подтвердить: $unknowns. Недоступные метрики никогда не заменяются на 0."
                } else {
                    "Из-за ограничений ОС и сети один тест не может подтвердить внутреннюю нагрузку оператора или скрытые проблемы маршрута."
                }
                LocaleCode.EN -> if (unknowns != null) {
                    "This test cannot confirm: $unknowns. Unavailable metrics are never replaced with 0."
                } else {
                    "Due to OS and network boundaries, a single client test cannot confirm operator-internal congestion or remote server throttling."
                }
            }
            return AssistantMessage(
                isUser = false,
                text = text,
                citations = report?.let { "Completeness=${it.componentScores.dataCompleteness}% • Confidence=${it.confidence.name}" }
            )
        }

        // 4. General "why is internet slow" / default evidence-grounded response
        if (report != null) {
            val exp = DeterministicFallbackExplainer.build(report, locale)
            val nextStep = exp.recommendedActions.firstOrNull()?.title
            val body = buildString {
                append(exp.headline)
                append("\n")
                append(exp.plainLanguageSummary)
                if (dl != null || ul != null || rtt != null) {
                    append("\nDL: ${dl ?: "N/A"} • UL: ${ul ?: "N/A"} • RTT: ${rtt ?: "N/A"}")
                }
                if (!nextStep.isNullOrBlank()) {
                    append("\n→ $nextStep")
                }
            }
            val cites = buildList {
                add("Status=${report.overallStatus.name}")
                add("Confidence=${report.confidence.name}")
                if (!evidenceList.isNullOrBlank()) add("Refs=[$evidenceList]")
            }.joinToString(" • ")
            return AssistantMessage(isUser = false, text = body, citations = cites)
        }

        val fallback = when (locale) {
            LocaleCode.UZ -> "Hozircha faqat joriy holat ma'lum: ${snap.transport.name}, signal=${sig ?: "N/A"}. Aniq sababni aniqlash uchun Diagnose bo'limida 6-bosqichli testni ishga tushiring."
            LocaleCode.RU -> "Сейчас доступно только текущее состояние: ${snap.transport.name}, сигнал=${sig ?: "N/A"}. Для точного анализа запустите 6-шаговую диагностику во вкладке «Диагностика»."
            LocaleCode.EN -> "Only live status is available so far: ${snap.transport.name}, signal=${sig ?: "N/A"}. Run the 6-step test in Diagnose to collect speed, DNS, and latency evidence."
        }
        return AssistantMessage(isUser = false, text = fallback, citations = "Live snapshot • ${snap.transport.name}")
    }

    private fun yesNo(value: Boolean?, locale: LocaleCode): String = when (value) {
        true -> when (locale) {
            LocaleCode.UZ -> "Ha"
            LocaleCode.RU -> "Да"
            LocaleCode.EN -> "Yes"
        }
        false -> when (locale) {
            LocaleCode.UZ -> "Yo'q"
            LocaleCode.RU -> "Нет"
            LocaleCode.EN -> "No"
        }
        null -> when (locale) {
            LocaleCode.UZ -> "Noma'lum"
            LocaleCode.RU -> "Неизвестно"
            LocaleCode.EN -> "Unknown"
        }
    }
}
