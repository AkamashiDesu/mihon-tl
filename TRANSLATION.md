# Reader translation

Go to **More → Settings → Translation**. Choose the language printed on the page or **Auto detect**, select your reading language, then choose an engine and tap **Save**. For example, try **Japanese → Vietnamese** if you read Japanese manga in Vietnamese. Manual selection helps with short lines and stylized lettering.

Open a chapter, tap the center of the page and choose **More options → Translate**. Check the saved choices, then tap **Translate**. The reader remembers your last confirmed choices.

- **This page** stops when you turn the page.
- **As I read** follows you into the next chapter. It follows the page used for reading progress.
- **Whole chapter** starts with the current page and loads all pages through the reader. This can use mobile data and provider quota. Keep the chapter open while it works.

Translated dialogue appears over the lettering on the page. Zoom or pan to read small print. Tap the center to open the reader controls. **Original** hides the overlays so you can see the unmodified art. **Translated** restores them without another request. Expand the arrow to see a selectable transcript of the translation or recognized original. **Retry** keeps successful pages and retries failures. **×** stops translation and clears results. Results stay in memory for the current chapter. The original art, manga files, library and backups are unchanged.

The reader temporarily uses its standard renderer and uncropped paged images during translation. Stopping translation restores the preferred renderer and border setting. WebGPU filters and paired spreads are unavailable while using the standard renderer.

## Recognize the lettering

Choose **Text recognition (OCR)** independently of the translation engine.

| OCR | When to use it |
| --- | --- |
| ML Kit | Default, bundled and offline. Locates and reads Japanese, Chinese, Korean and Latin lettering. |
| Tesseract + ML Kit | ML Kit finds the text, then Tesseract rereads each region. If ML Kit finds no text, Tesseract scans the page itself. Low-confidence results keep ML Kit’s reading. Downloads a verified [tessdata_best](https://github.com/tesseract-ocr/tessdata_best) model (12–15 MB per language and orientation) on first use, then works offline. Supports English, Japanese, Simplified Chinese and Korean. Choose the source or a layout. |
| Google Cloud Vision | Sends the page or its tiles to Google’s Document Text Detection API. Enable Cloud Vision on a billing-enabled project and provide its API key. Google may charge for every image or tile. Only choose this option if you want to upload page images. |

Start with **Auto detect**. For difficult pages, set **Lettering layout** to match the text printed on the page. An explicit source overrides the language hint.

- **Vertical manga** reads columns from the right and hints Japanese. For vertical Chinese, also set the source to Chinese. Tesseract uses the corresponding vertical model.
- **Manhua** hints Chinese and joins horizontal lines without adding spaces.
- **Manhwa** hints Korean and keeps word spacing.
- **Horizontal comic** reads left to right and hints English. For translated manga, set the language actually printed on the page.
- **Small lettering** enlarges small images and uses overlapping tiles on large pages to preserve fine print. Tall strips use tiles even by default. Extra tiles cost more with cloud OCR.

## Choose a translation engine

| Engine | Setup |
| --- | --- |
| ML Kit | Default. Translate once while connected to download language models, then read offline. |
| Local AI | Download a model below. Works offline on supported 64-bit phones. |
| Google Translate | No key. The unofficial web endpoint can change or throttle requests. |
| MyMemory | No key. The public service has usage limits. |
| DeepL | Enter an API Free or Pro key. A key ending in `:fx` selects the Free endpoint. |
| LibreTranslate | Enter a full `/translate` URL and a key if your instance requires one. |
| Google Gemini | Enter an API key and a model name supported by your account. |
| Azure AI Translator | Enter your Microsoft Translator key and region. |
| OpenAI-compatible AI | Enter the full chat completions URL, model name and optional bearer key. For a server on the same phone, try `http://127.0.0.1:8080/v1/chat/completions`. |

For Gemini, Local AI and OpenAI-compatible models, you can add a short instruction such as “Keep honorifics and use Mai for 舞.” Language support and quality vary by engine and model.

**Fallback** is off initially. Choosing a second engine allows the reader to retry the page with it if the first engine fails. The reader controls show which engine answered. Choose only on-device options for offline reading.

## Download and manage local AI

1. Select **Local AI**. The reader checks the processor, total RAM and free space and recommends the largest model that fits. Choose a smaller one for faster responses or if other apps use a lot of memory.
2. Tap **Fetch** on Wi-Fi. The app downloads a pinned file from Hugging Face, checks its size and SHA-256 and installs it in private storage. Keep the app open. Use **Pause** and then **Fetch** to resume partial downloads.
3. Select an installed model and tap **Save**. The first page can take longer to load. To change models or free space, return to **Manage local AI models**. **Delete** removes installed or partial files after confirmation.

| Model | Approximate download | Suggested phone RAM |
| --- | ---: | ---: |
| [Qwen3 0.6B](https://huggingface.co/litert-community/Qwen3-0.6B) | 614 MB | 4 GB |
| [Qwen2.5 1.5B](https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct) | 1.60 GB | 6 GB |
| [Qwen3 4B](https://huggingface.co/litert-community/Qwen3-4B) | 2.27 GB | 10 GB |

These estimates allow for memory reserved by Android. The storage check leaves about 512 MB free. Available memory at runtime, speed and heat vary by device. Local AI runs on the CPU through LiteRT-LM on ARM64 or x86_64. Use the 64-bit or universal APK. On a 32-bit phone choose ML Kit or an online engine.

## Privacy and limitations

ML Kit and Tesseract keep images on your phone. Cloud Vision receives images even when the translation engine runs offline. Online translation services receive recognized dialogue and, for AI, any extra instructions. Free services may include text in request URLs. Providers may log data, impose limits or charge per request. Custom servers require HTTPS except on loopback. Changes to a custom URL clear its saved key when confirmed. The app encrypts translation settings and keys with Android Keystore and excludes them and downloaded models from backups.

Each detected region is translated separately so changes in line breaks cannot move dialogue between bubbles. This can use more requests and gives providers less context than translating a full page together. The reader samples the surrounding color and fits text over the original lettering. This works best on plain speech bubbles. It cannot reconstruct detailed artwork behind text. Overlapping bubbles, decorative effects and mixed writing directions can still lead to misplaced or missed lines. Check **Original** and the transcript to distinguish a recognition problem from a translation problem.
