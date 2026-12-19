package io.github.kaboom420.replay.ai

internal enum class Language(val code: String, val vocabulary: String) {
    AUTO("auto", ""),
    EN("en", "Market data, candles, moving averages, strategy, fees, trades, stop loss, take profit."),
    RU("ru", "Торговый терминал. Рыночные данные, график, свечи, скользящие средние, стратегию, сделки, комиссии, стоп-лосс, тейк-профит, монетах."),
}

internal interface Account : Provider {
    suspend fun connect()
    suspend fun logout()
}

internal interface Recorder {
    fun finish()
    suspend fun record(): ByteArray
}

internal interface Transcriber {
    val ready: Boolean
    suspend fun transcribe(bytes: ByteArray, language: Language): String
}

internal expect fun account(): Account?
internal expect fun recorder(): Recorder?
internal expect fun transcriber(): Transcriber?
internal expect fun apiEnvironment(): String?
internal expect fun initialLanguage(): Language
internal const val RECORD_LIMIT = 45
internal const val VOICE_LIMIT = 3_000_000

/** Show a local shortcut for matching entries, with a second explicit click before execution. */
internal fun similarityRequest(words: String): Boolean {
    val text = words.lowercase()
    return (listOf("similar", "lookalike", "match", "похож", "подобн", "аналог").any { it in text } &&
        listOf("trade", "entry", "entries", "case", "coin", "candle", "сдел", "вход", "монет", "случа", "свеч").any { it in text })
}
