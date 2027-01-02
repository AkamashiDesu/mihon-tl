# Reader translation

Go to **More → Settings → Translation**. Choose the language printed on the page or **Auto detect**, select your reading language, then choose an engine and tap **Save**. For example, try **Japanese → Vietnamese** if you read Japanese manga in Vietnamese. Manual selection helps with short lines and stylized lettering.

Open a chapter, tap the center of the page and choose **Translate** in the top bar. Check the saved choices, then tap **Translate**. The reader remembers your last confirmed choices.

- **This page** stops when you turn the page.
- **As I read** follows you into the next chapter. It follows the page used for reading progress.
- **Whole chapter** starts with the current page and loads all pages through the reader. This can use mobile data and provider quota. Keep the chapter open while it works.

Translated dialogue appears over the lettering on the page. Zoom or pan to read small print. Tap the center to open the reader controls. **Original** hides the overlays so you can see the unmodified art. **Translated** restores them without another request. Expand the arrow to see a selectable transcript of the translation or recognized original. **Retry** keeps successful pages and retries failures. **×** stops live translation and hides the overlays for this chapter. Live translations stay in memory. Chapters prepared by the queue also have a saved copy.

The reader temporarily uses its standard renderer and uncropped paged images during translation. Stopping translation restores the preferred renderer and border setting. WebGPU filters and paired spreads are unavailable while using the standard renderer.

## Saved editions

Tap the center to reveal **Original / Translated** on a verified image edition or a page with a saved overlay. Original stays selected while the chapter is loaded. Reopening after the chapter is unloaded starts with translations again. For another engine, select Original before starting a new translation. Opening a chapter checks local files without starting a new translation job. An explicitly started **As I read** session can still follow you across chapters.

Saved text requires a complete chapter for the matching translation profile. InkLingo can display that text if there is no verified image edition. If a folder import finishes during reading, it honors your view choice. An active translation session takes priority.

Choose **InkLingo haptics** in Translation settings or **Narration settings** in the novel speech dialog. Off, Subtle (default) and Expressive affect InkLingo controls. Feedback depends on Android settings and device hardware.

## Comic lettering

Open **Translate → Lettering** to preview a font. **Auto** estimates regular, bold or condensed lettering from the original lines and the amount of ink in each bubble. The OCR engines do not reliably report exact font names. Choose sans serif, bold, condensed bold, serif, casual or monospace to override the estimate on every page. Android may substitute a font for characters the chosen face lacks.

For vertical text, InkLingo looks for clear space across the middle of the bubble and wraps the translation there. The reader checks the final lettering size and repeated word breaks. If text would be smaller than 11 sp at the current page scale or break repeatedly inside words, tap the **+** in the bubble to read the entire translation in a scrollable, selectable dialog. Close it with **OK**. The transcript remains available. Reopening narrow saved overlays can fit the lettering again against the original artwork without translating or changing the saved file. Manual font changes also work on saved pages.

## Download and translate in advance

| What to prepare | Where to start |
| --- | --- |
| Upcoming chapters | In the reader, open **Translate → As I read → Download and translate ahead**. Choose 1, 3, 5, 10, 20 or 50, then tap **Translate**. |
| Specific chapters | Long-press a chapter, select the others, then tap the translation icon in the top bar. |
| A whole comic | On its details page, tap the translation icon in the top bar. |
| Several comics | Long-press a library title, select the others, then tap the translation icon in the top bar. |

For a manual batch, review the chapter count, language, OCR and translation services before tapping **Add to queue**. A whole comic includes all chapters already listed for the title, including read chapters and alternate editions. Refresh titles first if chapters are missing. Each comic runs in reading order before the next one starts. The queue skips duplicate requests for pending chapters and reuses saved pages.

Lookahead starts off and only runs during **As I read** outside incognito mode. It follows the reader’s chapter order and filters. Moving into the next chapter adds another chapter to the end of the window. Stopping live translation stops new requests. Already queued chapters keep processing in the background.

Tap the translation icon or the progress banner in **Library**, or open **More → Settings → Translation**. The queue percentage counts completed chapters and the current fraction of a chapter. Adding more chapters can lower the percentage.

The reader shows an activity bar for a single page and a page count for a whole chapter. Allow notifications to see progress outside the app. Tap a queue notification to open its controls. Notifications omit comic titles and dialogue. Incognito reading suppresses live translation notifications.

Pause or cancel the queue at any time. If a chapter fails, fix the problem and resume, or skip the chapter. Check **Downloads** for paused downloads. Canceling translation leaves existing downloads and saved pages intact. A download already handed to InkLingo may finish. All pending chapters use the same translation settings. Finish or cancel the queue before changing languages or engines.

InkLingo reuses local and downloaded chapters. Missing chapters download through the normal downloader, including its Wi-Fi setting. Large batches use storage and can incur data costs or service charges. Cloud OCR may upload every page and online translation providers may receive the dialogue. Try a few chapters before selecting a whole library.

Completed chapters open with their overlays automatically when the translation settings match. Saved text and overlay positions stay in the app’s private storage, outside backups. They never modify the comic images or mark a chapter as read. If the source replaces pages, delete saved translations in **Settings → Translation** once the queue is empty, then prepare the affected chapters again. This removes all saved translations and keeps downloaded chapters.

## Recognize the lettering

Choose **Text recognition (OCR)** independently of the translation engine.

| OCR | When to use it |
| --- | --- |
| ML Kit | Default, bundled and offline. Locates and reads Japanese, Chinese, Korean and Latin lettering. |
| Offline consensus | Select a source or layout. Uses the same Tesseract download as below. Checks up to six small, short or damaged regions per tile. A doubled crop and Tesseract must agree on a single conservative spelling change. Keeps the first OCR text available in the original panel. With local AI as primary translator, enable the optional verification switch to allow at most one approved correction per page. The local model (including Qwen3 0.6B) can veto a candidate and cannot insert its own wording. |
| OCR.Space | Online. [Register for a free API key](https://ocr.space/ocrapi), enter it in the OCR settings and start with a single page you have permission to upload. Engine 2 detects scripts automatically and returns word boxes for vertical CJK. Review the [privacy policy](https://ocr.space/privacypolicy) before enabling it. InkLingo never switches to Engine 3. The service receives JPEG images, including lookahead and queued tiles. The [published free limits](https://ocr.space/ocrapi) include 1 MB per file, 500 requests/day/IP and 25,000/month. Each tile is a request. InkLingo also caps attempts per process at 10/minute and 100/24 hours. This local counter resets on restart. Provider limits still apply. Oversize tiles and service errors stop recognition. No automatic switch to another upload service. |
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

Select **Local AI → Browse Hugging Face** to explore public LiteRT-LM downloads. Search by keyword or enter an exact `owner/repository`, then choose a repository and file. Searches go to Hugging Face. Check the publisher, license and file size before fetching. “Uncensored” is a publisher label. Community models can produce unexpected output and compatibility varies by model and device. The browser filters out gated repositories and known accelerator-only files. For GGUF models, use a separate server with the OpenAI-compatible provider.

1. Select **Local AI**. The reader checks the processor, total RAM and free space and suggests a featured model based on available resources. Choose a smaller one for faster responses or if other apps use a lot of memory.
2. Tap **Fetch** on Wi-Fi. The app downloads a pinned file from Hugging Face, checks its size and SHA-256 and installs it in private storage. Keep the app open. Use **Pause** and then **Fetch** to resume partial downloads.
3. Select an installed model, choose a response style and tap **Save**. **Precise** limits variation and **Expressive** allows more variation. The first page can take longer to load. To change models or free space, return to **Manage local AI models**. **Delete** removes installed or partial files after confirmation.

| Model | Approximate download | Suggested phone RAM |
| --- | ---: | ---: |
| [Qwen3 0.6B](https://huggingface.co/litert-community/Qwen3-0.6B) | 614 MB | 4 GB |
| [Qwen2.5 1.5B](https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct) | 1.60 GB | 6 GB |
| [SmolLM3 3B](https://huggingface.co/litert-community/SmolLM3-3B) | 2.01 GB | 8 GB |
| [Qwen3 4B](https://huggingface.co/litert-community/Qwen3-4B) | 2.27 GB | 10 GB |
| [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) | 2.48 GB | 10 GB |
| [Gemma 4 E2B Uncensored MAX](https://huggingface.co/PeppX/gemma-4-e2b-uncensored-litertlm) | 2.55 GB | 10 GB |
| [Phi-4 Mini Instruct](https://huggingface.co/litert-community/Phi-4-mini-instruct) | 3.91 GB | 12 GB |

These estimates allow for memory reserved by Android. The download check leaves about 512 MB free. Keep extra space available for the runtime cache, which can approach the size of the model on first use. Deleting the model also clears its cache. Available memory at runtime, speed and heat vary by device. Local AI runs on the CPU through LiteRT-LM on ARM64 or x86_64. Use the 64-bit or universal APK. On a 32-bit phone choose ML Kit or an online engine.

## Privacy and limitations

ML Kit and Tesseract keep images on your phone. Cloud Vision or OCR.Space receives images when selected even when the translation engine runs offline. Online translation services receive recognized dialogue and, for AI, any extra instructions. Free services may include text in request URLs. Providers may log data, impose limits or charge per request. Custom servers require HTTPS except on loopback. Changes to a custom URL clear its saved key when confirmed. The app encrypts translation settings and keys with Android Keystore and excludes them and downloaded models from backups.

Each detected region is translated separately so changes in line breaks cannot move dialogue between bubbles. This can use more requests and gives providers less context than translating a full page together. The reader samples the surrounding color and fits text over the original lettering. This works best on plain speech bubbles. It cannot reconstruct detailed artwork behind text. Overlapping bubbles, decorative effects and mixed writing directions can still lead to misplaced or missed lines. Check **Original** and the transcript to distinguish a recognition problem from a translation problem.

## Preview 8 saved pages and queues

Open a completed saved chapter, tap the reader menu and expand the transcript. **Edit** lets you save one bubble at a time. **Retry with local AI** suggests a replacement from saved OCR when the original blocks align. It needs a selected local model and never falls back to a remote service. Review the draft before saving. Reopen the page to verify it. Dense bubbles favor the expanded transcript when the panel opens. Tall cached regions can reuse clear space in the original image without sending a new request. Missing streams, large images above four megapixels and pages above 256 regions keep the old geometry.

The Novels shelf exports saved overlays too. See [transfer and recovery](NOVELS.md#preview-8-transfer-and-recovery). The archive omits original OCR text, so restore needs the original images to see source dialogue. Restore the library first. Complete saved chapters in the library match by source, manga URL, chapter URL and language, even if numeric IDs change. The page count and translation profile must match when reading. Unmatched, ambiguous and incomplete chapters are skipped. Restored bubbles stay hidden when image dimensions differ or cannot be checked. A replacement scan with identical dimensions cannot be detected.

Set charging and Wi-Fi requirements before starting a new background queue. Android 8 uses unmetered networks instead. These scheduling constraints do not govern interactive translation or separate downloads. Estimates assume 50 KiB of text per novel section or 200 KiB per comic chapter. Images can require much more. Provider pricing is unknown. After an interrupted remote job, review usage before resuming because the last request might have been charged. Local queues can resume from their saved work.

## Gaminik folder bridge (optional)

1. In **More → Settings → Translation** expand **Gaminik → Folders and automatic export**. Pick a dedicated, writable local subfolder outside the download library. Both apps must be able to select it. InkLingo remembers the Android folder permission. Picking a different folder disables automatic staging and affects new jobs only.
2. Open a downloaded chapter → **Translate → Gaminik → Prepare existing downloads**. You can also select downloaded chapters from one title and use the bulk translation dialog. The optional automatic switch stages **all future successful comic downloads**, including other queues. It starts off. Turning it off leaves existing jobs running.
3. Wait for **Ready**. Open Gaminik → **Batch Image Translation**. For this chapter choose the displayed Ink folder’s **Source** as input and **Results** as output. Check direction, layout, recognition and engine costs. Tap **Start Translation** in Gaminik once per folder. InkLingo cannot start it, log in or read your balance. Gaminik can skip existing files, so use a fresh job for a new translation.
4. Return to the reader or tap **Scan results**. Android can run delayed checks roughly every 30 minutes while work is pending and storage allows. Resolve missing images, duplicates or access problems first. Re-select the same folder to restore a lost grant. If an exported file was interrupted or edited, remove the job and prepare a fresh one.
5. Open the downloaded chapter. InkLingo checks the original pages and imported images against their saved hashes. Once verified, the imported edition takes precedence over saved overlays. While checking, the original or matching saved text can appear. A partial or mismatched set never becomes a rendered edition. Rendered text cannot be edited like speech bubbles. Keep the original download.

**Matching and storage.** Each job uses its own folder. Inputs are numbered from 0001 in reader order. Results must preserve the exact number stem and pixel dimensions, with PNG, JPG/JPEG or WebP extensions. This is a conservative import rule, not a guarantee about Gaminik naming. Check every page before manually renaming unexpected results. Do not mix chapters. A complete set of byte-identical copies is rejected. Matching cannot determine whether the translation is accurate or detect all same-sized page swaps. Up to 2,000 still images per job, 48 MiB and 48 megapixels per page. No PDF, animated-page or split-page workflow.

Allow space for the exported source, Gaminik output and private imported images in addition to your original. Actual sizes vary. **Remove job** deletes the private copy and cancels InkLingo processing. It cannot stop a batch in Gaminik. Shared files remain until you delete them yourself. Keep private imports out of backups by retaining separate copies of any results you want to transfer.

**Privacy and costs.** Anyone with folder access may see the pages. A synced provider may upload them. Gaminik’s online engines can receive recognized text and cloud OCR can receive images. Gaminik lists 200,000 batch characters daily for Yearly+ and may charge coins for some engines. See [pricing](https://www.gaminik.net/pricing.html) and [privacy](https://www.gaminik.net/privacy.html). InkLingo does not call Gaminik servers.
