# Optional strategy assistant

[Home](../README.md) · [Strategy syntax](strategy-language.md) · [Local MCP tools](mcp.md)

The editor and simulator work offline on the generated sample and cached history. The assistant prepares text for a model, checks the returned program locally and leaves the decision to use it with you.

![Assistant and strategy editor side by side](assets/assistant-1280.png)

## First draft

1. Open **Assistant → Write**. Type, dictate or paste a prompt such as “Enter long when RSI crosses back above 30 below the daily VWAP. Use an ATR stop and a target three times as far away. Only enter when flat.”
2. Use **Preview** to check the text and the attached example. Remove any private material. **Send** uses the connected provider. You can also copy the preview to a separate tool and use **Paste a generated strategy**.
3. Review the answer, including fees, position size, time units and tick arithmetic. A valid script offers **Open in editor**. This changes the draft and leaves the previous draft available to restore. It starts no backtest or forward account.
4. Run on a small period and inspect an entry. Save a named revision before using **Forward**. An AI-generated script follows the same execution rules as a handwritten one.

| Mode | Information used |
| --- | --- |
| Write | Prompt, supported syntax and a built-in example |
| Revise | Prompt, draft and current diagnostic |
| Trade | Selected signal, guard, source lines and prior/current values |
| Audit | Summary of a completed simulation |
| Challenge | Truncated candle window and common scoring rules. The human choice and answer key stay out of the model request. |

For a local historical comparison, select a trade and enter “Find similar entries”. Use the suggested search action and reveal returns separately. This path does not need a model.

## Connection options

- **ChatGPT via Codex on desktop**. Install the [official Codex CLI](https://developers.openai.com/codex/cli/) and make `codex` available on the desktop application's PATH. Choose **ChatGPT → Connect ChatGPT** and complete the browser login if asked. A compatible plan and available quota are required. The CLI uses a separate `CODEX_HOME` under the application data directory. Sign out from the assistant panel. This route uses [CLI authentication](https://developers.openai.com/codex/auth/) and [noninteractive execution](https://developers.openai.com/codex/noninteractive/). If the installed CLI lacks required options the request fails without a switch to API billing.
- **OpenAI API on desktop, Android or iOS**. Choose **API key**, supply a model ID available to your account and click **Connect with API key**. Desktop can read `OPENAI_API_KEY` when selected. The app checks model access then uses the [Responses API](https://developers.openai.com/api/reference/resources/responses/methods/create/) with `store=false`. API use has separate billing. Entered keys are held in memory, never added to strategy files, reports or account journals. Consult [provider data controls](https://developers.openai.com/api/docs/guides/your-data/) before submitting sensitive information.
- **Local model on desktop**. Run an OpenAI-compatible server on the same machine. Choose **Local**, enter its port and an exact model ID from `GET /v1/models`. Use **Connect local model**. The client sends chat requests to `http://127.0.0.1:<port>/v1/chat/completions` without a key. Check that the selected server actually runs locally and how it stores prompts.
- **Manual on every platform**. Copy text to the provider you choose and paste a full strategy into the validation field. The hosted web app supports only this route. Never put API keys in the browser app, prompts or examples.

External services have their own access and pricing terms. The application does not ship a model subscription. The [MCP server](mcp.md) is a separate interface for clients that want to run local analyses.

## Offline dictation

On desktop the microphone button uses [whisper.cpp](https://github.com/ggml-org/whisper.cpp) locally. This optional component is installed separately. From a checked-out copy of the project, on a machine with Python 3.12+, CMake and a C++ compiler, run

```sh
python3 tools/install_voice.py
```

The installer checks the pinned source and [quantized multilingual model](https://huggingface.co/ggerganov/whisper.cpp) before installation. Allow space for the roughly 574 MB model, source and build files. Use the same `MARKET_REPLAY_HOME` as the app if you override its default directory. The installer refuses to overwrite an existing setup. The binary, license and model go into `voice/`. Restart the app after setup.

Choose automatic language detection, Russian or English. Record at most 45 seconds. The desktop transcriber sends the audio to a local process. Review the transcript before sending **text** to a model. Check decimals and phrases like “below” and “above” especially carefully. A correct transcription still needs a review of the generated code.

On a phone or in the browser, use your keyboard's dictation if available. Its privacy and networking behavior depends on your operating system and keyboard.

[Provider code](../src/commonMain/kotlin/io/github/kaboom420/replay/ai) · [CLI and speech](../src/jvmMain/kotlin/io/github/kaboom420/replay/ai) · [Provider tests](../src/jvmTest/kotlin/io/github/kaboom420/replay/AssistantTest.kt)
