# Reader translation

Open a chapter, tap the center of the page, then choose **More options → Translate**. Pick the language printed on the page, your reading language, and a mode.

- **This page** stops when you turn the page.
- **As I read** follows the selected page, including into the next chapter. In a two-page spread it follows the page used for reading progress.
- **Whole chapter** loads the remaining pages through the existing reader, starting with your current page. It can use mobile data. Wait for the counter to finish before reading, or start reading while it works.

Use the arrow to collapse the panel without stopping translation. **Retry** reprocesses failed pages. Close the panel with **×** to stop and clear the results. Starting again, leaving the chapter, or closing the reader also clears the translated text. Nothing is written to the manga files, downloads, or backups.

Text recognition runs on the phone. The panel displays the recognized dialogue in translated form, leaving the artwork available for comparison. Decorative lettering, vertical text, panel order, and very long strips can cause missed or misordered lines.

## On-device translation

**ML Kit** downloads language models on first use. To prepare for offline reading, translate a page containing text while connected, then download your chapters as usual. For best results choose the correct source script. Japanese, Chinese, Korean, and Latin-script recognition are bundled.

## AI server

Choose **AI server** to send recognized text to your chosen OpenAI-compatible chat completions endpoint. Only use a provider you trust. Remote providers may retain the text and charge for each page. The reader keeps the endpoint, model and optional bearer key in memory for this session. Page images stay on the phone during translation.

For local inference, run a compatible server such as llama.cpp separately on the phone. For example, a quantized multilingual instruction model such as Qwen2.5-3B-Instruct in GGUF Q4_K_M format can run on many high-end phones. Check available memory and the model license before downloading. Bind the server to loopback only and enter its model alias. The default URL is `http://127.0.0.1:8080/v1/chat/completions`. The app does not download or host the model for this option.

Remote endpoints must use HTTPS. Supply the full chat completions URL, model name and key, if required. Redirects are disabled. If translation pauses, verify the URL, model name, credentials and server availability before retrying.
