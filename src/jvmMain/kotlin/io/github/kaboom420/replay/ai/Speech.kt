package io.github.kaboom420.replay.ai

import io.github.kaboom420.replay.JvmStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException

/** Recording is always explicit, memory-only, and bounded even if the user walks away. */
internal class Microphone : Recorder {
    private val stop = AtomicBoolean()

    override fun finish() { stop.set(true) }

    override suspend fun record(): ByteArray = runInterruptible(Dispatchers.IO) {
        val audio = AudioFormat(16_000f, 16, 1, true, false)
        val line = try {
            AudioSystem.getTargetDataLine(audio).also { it.open(audio) }
        } catch (_: IllegalArgumentException) {
            error("No compatible 16 kHz microphone. Try importing a WAV.")
        } catch (_: LineUnavailableException) {
            error("Microphone unavailable. Check your audio permissions.")
        }
        try {
            val pcm = ByteArray(32_000 * MAX_SECONDS)
            val deadline = System.nanoTime() + MAX_SECONDS * 1_000_000_000L
            var length = 0
            line.start()
            while (!stop.get() && length < pcm.size && System.nanoTime() < deadline) {
                val n = minOf(pcm.size - length, line.available(), 4096) and -2
                if (n <= 0) Thread.sleep(16) else {
                    val read = line.read(pcm, length, n)
                    if (read < 0) break
                    length += read
                }
            }
            check(length >= 8_000) { "Recording too short. Check the microphone and try again." }
            val wav = ByteArrayOutputStream()
            AudioInputStream(ByteArrayInputStream(pcm, 0, length), audio, length / 2L).use {
                AudioSystem.write(it, AudioFileFormat.Type.WAVE, wav)
            }
            pcm.fill(0)
            wav.toByteArray()
        } finally {
            line.close()
        }
    }

    companion object { const val MAX_SECONDS = RECORD_LIMIT }
}

/**
 * Multilingual CPU transcription over a private pipe. Audio is never included in a model
 * provider's prompt. The user can correct the transcript before requesting a draft.
 *
 * @see <a href="https://github.com/ggml-org/whisper.cpp">whisper.cpp</a>
 */
internal class Speech(
    private val root: Path = JvmStorage.root,
    private val program: Path = System.getenv("REPLAY_WHISPER_CLI")?.let(Path::of)
        ?: root.resolve("voice").resolve(if (System.getProperty("os.name").startsWith("Windows")) "whisper-cli.exe" else "whisper-cli"),
    private val model: Path = System.getenv("REPLAY_WHISPER_MODEL")?.let(Path::of) ?: root.resolve("voice/model.bin"),
) : Transcriber {
    override val ready get() = Files.isRegularFile(program) && Files.isExecutable(program) && Files.isRegularFile(model)

    override suspend fun transcribe(bytes: ByteArray, language: Language): String = runInterruptible(Dispatchers.IO) {
        require(ready) { "Install whisper.cpp and a multilingual model first." }
        require(bytes.size in 45..MAX_BYTES && bytes.decodeToString(0, 4) == "RIFF" &&
            bytes.decodeToString(8, 12) == "WAVE") { "Use a short 16 kHz PCM WAV." }
        AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes)).use {
            require(it.frameLength in 1..16_000L * Microphone.MAX_SECONDS &&
                it.format.sampleRate == 16_000f && it.format.channels in 1..2 &&
                it.format.encoding == AudioFormat.Encoding.PCM_SIGNED && it.format.sampleSizeInBits == 16) {
                "Use 16-bit PCM, 16 kHz, mono or stereo, up to ${Microphone.MAX_SECONDS}s."
            }
        }
        scratch(root) { folder ->
            val destination = folder.resolve("words").toAbsolutePath()
            val args = listOf("-np", "-nt", "-ng", "-t", "5", "-l", language.code, "-m",
                model.toAbsolutePath().toString(), "-f", "-", "-otxt", "-of", destination.toString()) +
                if (language.vocabulary.isBlank()) emptyList() else listOf("--prompt", language.vocabulary)
            val status = Subprocess(folder, program.toAbsolutePath().toString()).run(args, bytes, 180)
            val file = folder.resolve("words.txt")
            check(status == 0 && Files.exists(file)) { "Voice recognition failed. Check your model and whisper-cli." }
            val text = JvmStorage.readText(file, 32_000).trim().replace(Regex("\\s+"), " ")
            require(text.length in 1..6000) { "Could not recognize speech. Try again." }
            text
        }
    }

    companion object { const val MAX_BYTES = VOICE_LIMIT }
}

internal actual fun account(): Account? = Subscription()
internal actual fun recorder(): Recorder? = Microphone()
internal actual fun transcriber(): Transcriber? = Speech()
internal actual fun apiEnvironment(): String? = System.getenv("OPENAI_API_KEY")
internal actual fun initialLanguage(): Language =
    if (java.util.Locale.getDefault().language == "ru") Language.RU else Language.AUTO
