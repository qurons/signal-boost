package ai.signalboost.diagnostics

import ai.signalboost.ai.AiExplanation
import ai.signalboost.ai.AiLikelyCause
import ai.signalboost.ai.AiRecommendedAction
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.domain.DiagnosticReport

/**
 * Deterministic localized explanation generator (`fallback-1.0.0`) supporting EN, UZ, RU (ADR-010).
 * Used offline, when AI is disabled, or whenever LLM validation/provider fails (FR-AI-004).
 */
object DeterministicFallbackExplainer {

    const val FALLBACK_VERSION = "fallback-1.0.0"

    fun build(
        report: DiagnosticReport,
        locale: LocaleCode = LocaleCode.EN,
        status: AiValidationStatus = AiValidationStatus.FALLBACK_OFFLINE
    ): AiExplanation {
        val primary = report.findings.firstOrNull { it.category != HypothesisCode.DEVICE_OR_OS_LIMITATION }
            ?: report.findings.firstOrNull()

        val allEvidenceRefs = report.findings.flatMap { it.evidenceRefs }.distinct()
        val likelyCauses = report.findings.take(3).map { f ->
            AiLikelyCause(
                code = f.category,
                confidence = f.confidence,
                evidenceRefs = f.evidenceRefs
            )
        }

        val (headline, summary) = headlineAndSummary(primary?.category, report, locale)

        val actionCodes = report.findings
            .flatMap { it.allowedActionCodes }
            .distinct()
            .ifEmpty { listOf(ActionCode.RETEST_SAME_NETWORK) }
            .take(3)

        val actions = actionCodes.map { localizeAction(it, locale) }

        val alternatives = report.findings
            .flatMap { it.alternativeHypotheses }
            .distinct()
            .ifEmpty { listOf(defaultAlternative(locale)) }

        val unknowns = report.unknowns.ifEmpty { listOf(defaultUnknown(locale)) }

        return AiExplanation(
            schemaVersion = "1.0",
            headline = headline,
            plainLanguageSummary = summary,
            likelyCauses = likelyCauses,
            evidenceRefs = allEvidenceRefs,
            alternativeExplanations = alternatives,
            unknowns = unknowns,
            recommendedActions = actions,
            retestRecommended = primary?.category != null,
            fallbackUsed = true,
            validationStatus = status,
            provider = "deterministic-fallback",
            modelId = FALLBACK_VERSION,
            promptVersion = FALLBACK_VERSION
        )
    }

    private fun headlineAndSummary(
        category: HypothesisCode?,
        report: DiagnosticReport,
        locale: LocaleCode
    ): Pair<String, String> = when (locale) {
        LocaleCode.UZ -> when (category) {
            null -> "Ulanish ko'rsatkichlari me'yorda" to
                "O'lchangan radio va internet ko'rsatkichlari jiddiy cheklovlarsiz ishladi. Natijani vaqt o'tishi bilan qayta tekshirib borishingiz mumkin."
            HypothesisCode.INSUFFICIENT_EVIDENCE -> "Aniq xulosa uchun ma'lumot yetarli emas" to
                "Ishonchli sababni aniqlash uchun yetarli yangi ma'lumot to'planmadi (test bekor qilingan, ma'lumot eskirgan yoki tarmoq o'zgargan bo'lishi mumkin)."
            HypothesisCode.ACCESS_NETWORK_UNAVAILABLE -> "Internetga kirish tasdiqlanmadi" to
                "Qurilma tasdiqlangan internet ulanishini ko'rmayapti yoki captive portal (tarmoqqa kirish sahifasi) ulanishni to'sib turibdi."
            HypothesisCode.RADIO_POWER_LIMITATION, HypothesisCode.RADIO_QUALITY_LIMITATION -> "Mobil radio signali zaif yoki shovqinli" to
                "O'lchangan uyali radio ko'rsatkichlari zaif qamrov yoki shovqinga mos kelmoqda. Joylashuvni biroz o'zgartirib qayta test qilish foyda berishini tekshirish mumkin."
            HypothesisCode.WIFI_LINK_LIMITATION -> "Mahalliy Wi-Fi signali kuchsiz" to
                "Qurilma va router o'rtasidagi Wi-Fi signali past darajada. Routerga yaqinroq borish yoki 5 GHz / 2.4 GHz diapazonini sinab ko'rish tavsiya etiladi."
            HypothesisCode.TRANSPORT_PATH_LIMITATION_POSSIBLE -> "Signal yaxshi, ammo internet tezligi past" to
                "Mahalliy signal ko'rsatkichlari yetarli ko'rinmoqda, biroq yakuniy tezlik past chiqdi. Bu holatda marshrut, test serveri yoki tarmoq yuklamasi ta'sir qilayotgan bo'lishi mumkin."
            HypothesisCode.HIGH_RTT, HypothesisCode.HIGH_JITTER, HypothesisCode.OBSERVED_PACKET_LOSS -> "Ulanish kechikishi yoki beqarorligi yuqori" to
                "Test davomida yuqori javob vaqti (RTT), jitter yoki paket yo'qotilishi kuzatildi. Bu video qo'ng'iroq va interaktiv ilovalarda sekinlikka sabab bo'lishi mumkin."
            HypothesisCode.DNS_RESOLUTION_DELAY -> "DNS javob vaqti sekin" to
                "Sayt manzillarini aniqlash (DNS) kutilganidan uzoq davom etdi, bu sahifalar ochilishini kechiktirishi mumkin."
            HypothesisCode.LOW_THROUGHPUT -> "Internet o'tkazuvchanligi past" to
                "O'lchangan yuklab olish yoki yuklash tezligi past chiqdi. Boshqa test serveri bilan qayta tekshirish sababni toraytirishga yordam beradi."
            HypothesisCode.ENDPOINT_LIMITATION_POSSIBLE -> "Test serverida muammo bo'lishi mumkin" to
                "Tanlangan test serveri sog'lom javob bermadi; bu umumiy internet uzilishini anglatmaydi. Boshqa serverda qayta sinab ko'ring."
            HypothesisCode.DEVICE_OR_OS_LIMITATION -> "Radio metrikalari ushbu qurilmada cheklangan" to
                "Qurilma OS cheklovi yoki ruxsat berilmaganligi sababli radio ko'rsatkichlari o'qilmadi; baholash faqat internet testlariga asoslandi."
        }

        LocaleCode.RU -> when (category) {
            null -> "Показатели подключения в норме" to
                "Измеренные параметры радиосигнала и интернета не выявили существенных ограничений."
            HypothesisCode.INSUFFICIENT_EVIDENCE -> "Недостаточно данных для надёжного вывода" to
                "Не удалось собрать достаточно свежих и полных данных (тест отменён, данные устарели или сеть сменилась во время измерения)."
            HypothesisCode.ACCESS_NETWORK_UNAVAILABLE -> "Нет подтверждённого доступа в интернет" to
                "Система не подтверждает доступ к интернету или требуется вход через captive portal."
            HypothesisCode.RADIO_POWER_LIMITATION, HypothesisCode.RADIO_QUALITY_LIMITATION -> "Слабый или зашумлённый мобильный сигнал" to
                "Измеренные радиопараметры указывают на возможное ограничение покрытия или помехи. Попробуйте сменить место и повторить тест."
            HypothesisCode.WIFI_LINK_LIMITATION -> "Слабый локальный сигнал Wi-Fi" to
                "Уровень сигнала Wi-Fi между устройством и роутером низкий. Подойдите ближе к роутеру и повторите измерение."
            HypothesisCode.TRANSPORT_PATH_LIMITATION_POSSIBLE -> "Сигнал хороший, но скорость интернета низкая" to
                "Локальный сигнал достаточен, однако сквозная скорость низкая. Причина может быть на маршруте, сервере или на стороне загрузки сети."
            HypothesisCode.HIGH_RTT, HypothesisCode.HIGH_JITTER, HypothesisCode.OBSERVED_PACKET_LOSS -> "Высокая задержка или нестабильность соединения" to
                "Зафиксированы повышенное время отклика, джиттер или потери пакетов, что влияет на звонки и интерактивные сервисы."
            HypothesisCode.DNS_RESOLUTION_DELAY -> "Задержка разрешения DNS" to
                "Ответ DNS занял больше обычного времени, что может замедлять открытие сайтов."
            HypothesisCode.LOW_THROUGHPUT -> "Низкая пропускная способность соединения" to
                "Измеренная скорость загрузки или отдачи ниже комфортного уровня. Повторный тест с другим сервером поможет сузить причину."
            HypothesisCode.ENDPOINT_LIMITATION_POSSIBLE -> "Возможное ограничение тестового сервера" to
                "Выбранный тестовый сервер ответил с ошибкой. Повторите тест на резервном сервере."
            HypothesisCode.DEVICE_OR_OS_LIMITATION -> "Радиометрики недоступны на этом устройстве" to
                "Из-за ограничений ОС или разрешений радиоданные не считаны; оценка основана только на сквозных тестах."
        }

        LocaleCode.EN -> when (category) {
            null -> "Connection measurements look healthy" to
                "Observed radio and end-to-end performance metrics did not trigger degradation rules (confidence: ${report.confidence})."
            HypothesisCode.INSUFFICIENT_EVIDENCE -> "Not enough reliable data for a diagnosis" to
                "We could not collect enough fresh, valid measurements to identify a likely cause. Please run another test when ready."
            HypothesisCode.ACCESS_NETWORK_UNAVAILABLE -> "Internet access is not validated" to
                "The device does not report validated internet connectivity or a captive portal sign-in is blocking access."
            HypothesisCode.RADIO_POWER_LIMITATION, HypothesisCode.RADIO_QUALITY_LIMITATION -> "Cellular radio signal is weak or noisy" to
                "Measured cellular radio metrics are consistent with weak coverage or interference. Moving to another spot and retesting can verify whether this helps."
            HypothesisCode.WIFI_LINK_LIMITATION -> "Local Wi-Fi link signal is weak" to
                "Your local Wi-Fi signal was weak during this test. Moving closer to the router or comparing with cellular can help isolate the cause."
            HypothesisCode.TRANSPORT_PATH_LIMITATION_POSSIBLE -> "Signal looks good, but internet speed is low" to
                "Local radio metrics appear adequate, yet end-to-end throughput was low. The routing path, test server, or network load may be contributing."
            HypothesisCode.HIGH_RTT, HypothesisCode.HIGH_JITTER, HypothesisCode.OBSERVED_PACKET_LOSS -> "Connection latency or stability is degraded" to
                "Elevated response time, jitter, or packet loss was observed, which can cause lag in video calls and interactive apps."
            HypothesisCode.DNS_RESOLUTION_DELAY -> "DNS lookup response is slow" to
                "DNS resolution took longer than expected, which can slow down how quickly websites and apps start loading."
            HypothesisCode.LOW_THROUGHPUT -> "Measured internet throughput is low" to
                "Download or upload goodput was low during this test. Retesting against a second endpoint can help narrow down the path."
            HypothesisCode.ENDPOINT_LIMITATION_POSSIBLE -> "Test server may be degraded" to
                "The selected measurement server reported an unhealthy state; this does not prove a general internet outage."
            HypothesisCode.DEVICE_OR_OS_LIMITATION -> "Radio metrics unavailable on this device" to
                "Radio metrics were unavailable due to OS or permission limits; this result is based on internet performance observations only."
        }
    }

    private fun localizeAction(code: ActionCode, locale: LocaleCode): AiRecommendedAction = when (locale) {
        LocaleCode.UZ -> when (code) {
            ActionCode.RETEST_SAME_NETWORK -> AiRecommendedAction(
                code, "Shu tarmoqda qayta test qiling",
                listOf("Joriy tarmoqni o'zgartirmang", "Yana bir marta tezkor diagnostika bajaring"),
                "Natija barqarorligini tasdiqlash"
            )
            ActionCode.RETEST_SECOND_ENDPOINT -> AiRecommendedAction(
                code, "Boshqa test serveri bilan sinab ko'ring",
                listOf("Shu ulanishda qoling", "Boshqa mintaqadagi test serverini tanlab qayta test qiling"),
                "Muammo faqat bitta serverga bog'liqligini tekshirish"
            )
            ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS -> AiRecommendedAction(
                code, "Deraza yoniga yoki ochiq joyga o'ting",
                listOf("Qalin devorlardan uzoqlashing", "Bir necha soniya kuting va qayta test qiling"),
                "Radio signal kuchi (RSRP) yaxshilanishini tekshirish"
            )
            ActionCode.MOVE_CLOSER_TO_ROUTER -> AiRecommendedAction(
                code, "Wi-Fi routerga yaqinroq boring",
                listOf("Router bilan to'siqlarni kamaytiring", "Qayta test qilib farqni solishtiring"),
                "Mahalliy Wi-Fi signalini kuchaytirish"
            )
            ActionCode.TRY_5GHZ_OR_24GHZ_BAND -> AiRecommendedAction(
                code, "Boshqa Wi-Fi diapazonini (5 GHz / 2.4 GHz) sinang",
                listOf("Wi-Fi sozlamalaridan muqobil diapazonni tanlang", "Qayta diagnostika o'tkazing"),
                "Shovqin yoki masofa ta'sirini kamaytirish"
            )
            ActionCode.SWITCH_TO_WIFI_IF_AVAILABLE -> AiRecommendedAction(
                code, "Mavjud bo'lsa Wi-Fi tarmog'iga ulaning",
                listOf("Ishonchli Wi-Fi tarmog'ini yoqing", "Ulanishni qayta tekshiring"),
                "Zaif uyali qamrovni chetlab o'tish"
            )
            ActionCode.COMPARE_WITH_CELLULAR -> AiRecommendedAction(
                code, "Mobil internet bilan solishtiring",
                listOf("Wi-Fi ni vaqtincha o'chiring", "Mobil tarmoqda alohida test bajaring"),
                "Muammo mahalliy Wi-Fi yoki provayderdaligini ajratish"
            )
            ActionCode.CHECK_AIRPLANE_AND_SIM -> AiRecommendedAction(
                code, "Parvoz rejimi va SIM holatini tekshiring",
                listOf("Parvoz rejimi o'chiqligini tekshiring", "SIM karta faolligini tasdiqlang va qayta sinang"),
                "Asosiy tarmoq ulanishini tiklash"
            )
            ActionCode.TOGGLE_MOBILE_DATA -> AiRecommendedAction(
                code, "Mobil ma'lumotlarni o'chirib qayta yoqing",
                listOf("Mobil internetni 10 soniyaga o'chiring", "Qayta yoqing va qayta test qiling"),
                "Ulanish sessiyasini yangilash"
            )
            ActionCode.COMPLETE_CAPTIVE_PORTAL_LOGIN -> AiRecommendedAction(
                code, "Tarmoqqa kirish (Captive Portal) sahifasini yakunlang",
                listOf("Brauzerda tarmoq autentifikatsiyasini tugating", "SignalBoost AI ga qaytib qayta test qiling"),
                "Internetga chiqish ruxsatini ochish"
            )
            ActionCode.CHECK_PRIVATE_DNS_OR_VPN -> AiRecommendedAction(
                code, "VPN yoki Maxfiy DNS sozlamalarini tekshiring",
                listOf("Faol VPN yoki maxsus DNS borligini tekshiring", "Vaqtincha standart holatda qayta test qiling"),
                "Kechikish VPN/DNS tufayli ekanini aniqlash"
            )
            ActionCode.REVIEW_OPTIONAL_PERMISSIONS -> AiRecommendedAction(
                code, "Ixtiyoriy ruxsatnomalarni ko'rib chiqing",
                listOf("Sozlamalarda radio o'lchov ruxsatlarini ko'ring", "Ruxsat bergach qayta test qiling"),
                "Qurilma qo'llab-quvvatlaydigan radio metrikalarni ko'rish"
            )
        }

        LocaleCode.RU -> when (code) {
            ActionCode.RETEST_SAME_NETWORK -> AiRecommendedAction(
                code, "Повторите тест в этой же сети",
                listOf("Не переключайте сеть", "Запустите быструю диагностику повторно"),
                "Проверить воспроизводимость результата"
            )
            ActionCode.RETEST_SECOND_ENDPOINT -> AiRecommendedAction(
                code, "Проверьте другой тестовый сервер",
                listOf("Оставайтесь в той же сети", "Выберите альтернативный сервер и повторите тест"),
                "Исключить проблему конкретного сервера"
            )
            ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS -> AiRecommendedAction(
                code, "Подойдите к окну или выйдите на открытое место",
                listOf("Отойдите от плотных стен", "Подождите несколько секунд и повторите тест"),
                "Проверить улучшение уровня радиосигнала"
            )
            ActionCode.MOVE_CLOSER_TO_ROUTER -> AiRecommendedAction(
                code, "Подойдите ближе к Wi-Fi роутеру",
                listOf("Уменьшите препятствия между телефоном и роутером", "Повторите измерение"),
                "Проверить влияние локального Wi-Fi канала"
            )
            ActionCode.TRY_5GHZ_OR_24GHZ_BAND -> AiRecommendedAction(
                code, "Попробуйте другой диапазон Wi-Fi (5 / 2.4 ГГц)",
                listOf("Переключите диапазон в настройках Wi-Fi", "Повторите диагностику"),
                "Снизить помехи или увеличить радиус действия"
            )
            ActionCode.SWITCH_TO_WIFI_IF_AVAILABLE -> AiRecommendedAction(
                code, "Подключитесь к Wi-Fi при наличии",
                listOf("Включите доверенную сеть Wi-Fi", "Повторите проверку"),
                "Обойти слабое сотовое покрытие"
            )
            ActionCode.COMPARE_WITH_CELLULAR -> AiRecommendedAction(
                code, "Сравните с мобильной сетью",
                listOf("Временно отключите Wi-Fi", "Выполните отдельный тест по сотовой сети"),
                "Отделить проблему Wi-Fi от сотового доступа"
            )
            ActionCode.CHECK_AIRPLANE_AND_SIM -> AiRecommendedAction(
                code, "Проверьте авиарежим и SIM-карту",
                listOf("Убедитесь, что авиарежим выключен", "Проверьте статус SIM и повторите тест"),
                "Восстановить базовое подключение"
            )
            ActionCode.TOGGLE_MOBILE_DATA -> AiRecommendedAction(
                code, "Перезапустите мобильную передачу данных",
                listOf("Выключите мобильные данные на 10 секунд", "Включите снова и повторите тест"),
                "Обновить сетевую сессию"
            )
            ActionCode.COMPLETE_CAPTIVE_PORTAL_LOGIN -> AiRecommendedAction(
                code, "Завершите вход в сеть (Captive Portal)",
                listOf("Пройдите авторизацию на странице сети", "Вернитесь и повторите тест"),
                "Открыть доступ в интернет"
            )
            ActionCode.CHECK_PRIVATE_DNS_OR_VPN -> AiRecommendedAction(
                code, "Проверьте настройки VPN и Private DNS",
                listOf("Проверьте, активен ли VPN или сторонний DNS", "Протестируйте со стандартными настройками"),
                "Проверить влияние VPN/DNS на задержку"
            )
            ActionCode.REVIEW_OPTIONAL_PERMISSIONS -> AiRecommendedAction(
                code, "Проверьте необязательные разрешения",
                listOf("Откройте экран возможностей устройства", "При желании разрешите чтение радиоданных и повторите тест"),
                "Получить доступные радиометрики устройства"
            )
        }

        LocaleCode.EN -> when (code) {
            ActionCode.RETEST_SAME_NETWORK -> AiRecommendedAction(
                code, "Retest on the same network",
                listOf("Keep the current connection active", "Run another quick diagnosis"),
                "Check whether the observation is repeatable"
            )
            ActionCode.RETEST_SECOND_ENDPOINT -> AiRecommendedAction(
                code, "Repeat against a second test endpoint",
                listOf("Keep the same network connection", "Run a test against an alternate server"),
                "Check whether the delay or slowdown is endpoint-specific"
            )
            ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS -> AiRecommendedAction(
                code, "Move near a window or outdoors",
                listOf("Step away from thick indoor obstructions", "Wait a few seconds and retest"),
                "Verify whether cellular radio metrics improve"
            )
            ActionCode.MOVE_CLOSER_TO_ROUTER -> AiRecommendedAction(
                code, "Move closer to the Wi-Fi router",
                listOf("Reduce walls/distance to the router", "Retest to measure the delta"),
                "Check whether local Wi-Fi signal strength improves"
            )
            ActionCode.TRY_5GHZ_OR_24GHZ_BAND -> AiRecommendedAction(
                code, "Try switching Wi-Fi band (5 GHz / 2.4 GHz)",
                listOf("Select the alternate Wi-Fi band if available", "Run a comparison test"),
                "Reduce local interference or range attenuation"
            )
            ActionCode.SWITCH_TO_WIFI_IF_AVAILABLE -> AiRecommendedAction(
                code, "Switch to trusted Wi-Fi if available",
                listOf("Connect to a known Wi-Fi network", "Run a new diagnosis"),
                "Bypass weak cellular coverage"
            )
            ActionCode.COMPARE_WITH_CELLULAR -> AiRecommendedAction(
                code, "Compare separately with cellular",
                listOf("Switch explicitly to cellular data", "Run a comparable test"),
                "Separate local Wi-Fi/ISP issues from mobile access"
            )
            ActionCode.CHECK_AIRPLANE_AND_SIM -> AiRecommendedAction(
                code, "Check Airplane Mode and SIM status",
                listOf("Ensure Airplane Mode is off", "Verify your SIM is active and retest"),
                "Restore basic network connectivity"
            )
            ActionCode.TOGGLE_MOBILE_DATA -> AiRecommendedAction(
                code, "Toggle Mobile Data off and back on",
                listOf("Turn Mobile Data off for 10 seconds", "Re-enable it and retest"),
                "Refresh the mobile data session"
            )
            ActionCode.COMPLETE_CAPTIVE_PORTAL_LOGIN -> AiRecommendedAction(
                code, "Complete network sign-in (Captive Portal)",
                listOf("Open the Wi-Fi sign-in page in your browser", "Return and run a retest"),
                "Enable validated internet access"
            )
            ActionCode.CHECK_PRIVATE_DNS_OR_VPN -> AiRecommendedAction(
                code, "Check VPN or Private DNS settings",
                listOf("Check if a VPN or custom DNS is active", "Test temporarily with default settings"),
                "Determine whether VPN or DNS routing adds latency"
            )
            ActionCode.REVIEW_OPTIONAL_PERMISSIONS -> AiRecommendedAction(
                code, "Review optional diagnostic permissions",
                listOf("Open Capability & Permissions settings", "Grant optional radio permissions if desired and retest"),
                "Unlock supported radio metrics on this device"
            )
        }
    }

    private fun defaultAlternative(locale: LocaleCode): String = when (locale) {
        LocaleCode.UZ -> "Vaqtinchalik tarmoq yuklamasi yoki test serveri yo'nalishi natijaga ta'sir qilgan bo'lishi mumkin."
        LocaleCode.RU -> "Временная нагрузка сети или маршрут до тестового сервера могли повлиять на результат."
        LocaleCode.EN -> "Temporary network load or routing to the selected test server may affect this result."
    }

    private fun defaultUnknown(locale: LocaleCode): String = when (locale) {
        LocaleCode.UZ -> "Operatorning ichki tarmoq yuklamasi qurilmadan to'g'ridan-to'g'ri o'lchanmaydi."
        LocaleCode.RU -> "Внутренняя загрузка сети оператора не измеряется напрямую с устройства."
        LocaleCode.EN -> "Operator-internal network load cannot be measured directly from the handset."
    }
}
