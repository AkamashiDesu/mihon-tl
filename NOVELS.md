# Reading novels in InkLingo

Tap the book icon in the **Library** toolbar, or choose **More → Novels**. Tap **Import book** and choose a file in the Android picker.

- EPUB imports follow the spine in the book. InkLingo extracts text from unencrypted HTML and XHTML chapters. Image-only comics belong in the comic reader. The novel reader does not reproduce page artwork, scripts or complex layouts.
- Plain text supports UTF-8, or UTF-16 with a byte order mark. The reader recognizes common chapter headings. In either format it divides very long chapters into smaller sections.
- The file limit is 128 MiB for EPUB or 24 MiB for text. Decompressed EPUB content, individual chapters and total text also have limits to protect memory.
- The shelf, text, saved translations and downloaded voices are private to this installation and excluded from Android backups. Keep the original files. Removing a book deletes its imported copy and translations, leaving the original intact.

Tap the section title for the contents list. Use the arrows to change sections. **Reading style** adjusts text size, line spacing, serif type, and paper color. The reader saves the current passage when you scroll.

### Embedded fonts

Enable **Reading style → Use embedded EPUB font when available**. A previously imported book may need one reimport of the identical EPUB to add its font. This keeps the saved reading position and translations. The serif switch returns to a reader font.

InkLingo can load one normal, unencrypted TrueType or OpenType face from a manifest-listed stylesheet and font in the EPUB. It looks for a basic body, html or paragraph family or a single regular face. Fonts are limited to 8 MB, with a 512 KB stylesheet budget. Remote files, obfuscated fonts, complex CSS and per-span formatting are unsupported. Fonts remain private with the book and stay out of translation exports. Import only trusted books.

## Translation

Tap **Translate** to choose languages, a primary engine and an optional fallback. The first time, novel settings start with the [comic translation settings](TRANSLATION.md). After saving, novels keep their own preferences. Both readers share installed AI models. Novel translation uses the extracted text directly and skips image recognition.

- **As I read** translates the visible passage and up to seven more passages. It waits for you to scroll before doing more work. This is a good starting point for local AI.
- **Entire section** starts from your reading position and then finishes any missing earlier passages. Keep the section open. **Stop** keeps completed work.
- **Original**, **Translated** and **Bilingual** switch views instantly. Pending passages still show the original text. Reopening a book restores completed passages for your saved translation settings. A different language, model, style or prompt creates a separate translation.

### Translate in the background

- From **Novels → Translate**, select one or more books. InkLingo processes each book in turn, following the order of its sections.
- In the reader, open **Translate → Translate book or select sections**. Check individual sections or tap **Select all** for the whole book. Confirm the section count, languages and provider before tapping **Add to queue**.
- For a rolling window, use **Translate → As I read → Queue upcoming sections**. Choose 1, 3, 5, 10, 20 or 50. The default is off. The current section still follows your reading position. Later sections are prepared in full.

Return to **Novels** or tap the queue percentage in the reader to pause, resume, skip a failed section or cancel remaining work. Closing the book or stopping live translation stops adding upcoming sections. Already queued sections continue in the background. Allow notifications for progress outside the app. Online translation may incur charges even after you leave the reader.

The queue reuses saved passages, paragraph grouping and the glossary for each book. It leaves your reading position unchanged. Finish or cancel pending work before switching translation profiles or removing a queued book. Pausing or canceling keeps finished passages.

### Paragraphs per request

Use **Translate → Paragraphs per request** to choose a maximum of 1, 2, 3, 4, 6 or 8. **As I read** controls how far ahead InkLingo works. The paragraph setting controls how much text the engine sees in a single request. For example, a maximum of two can fill the eight-passage window in four requests. The default is one. Try two or three with **Precise** for Qwen3 0.6B. A larger model may improve the prose, but it can also repeat instructions.

Groups stop at already translated passages, the end of the section, or the engine’s input limit. Long paragraphs can take more than one passage. If the response loses or rearranges labels, InkLingo retries one passage and uses individual requests for that engine for the rest of the translation session. Changing the group size keeps previous work.

Novel AI instructions travel separately from the text. InkLingo checks incoming and saved translations for echoed instructions and model control tags. If you see text from an older preview, reopen the book and tap **Translate** to fill in rejected passages. A failed single passage can be retried without extra instructions, using Precise sampling for local AI. Your selected fallback can also run. These safeguards cannot detect every paraphrase or mistranslation.

A local engine keeps prose on the device. Online engines and online fallbacks receive the passages they translate and may bill for use. Choose an explicit source language for mixed-language books or if detection gets it wrong.

## Glossary

Open **Glossary** at the top of a section. Each book has a separate list for each translation language. Choose the target under **Translate** first. Search in either language, tap a term to correct or remove it, or use **Add** to enter the original spelling and preferred translation.

- **Learn terms as I read** is on by default. It compares each new passage with its translation on the device, without extra AI requests. It looks for capitalized names, Chinese surnames and place cues, Japanese honorifics, and other patterns. It skips ambiguous pairs when possible. It can miss names or guess incorrectly, particularly in languages without capitalization. Review entries marked **Automatically added**.
- Turning learning off keeps saved terms active. Manual choices take priority. Removed terms stay excluded from learning until you add them back.
- The reader checks each request for matching terms. Matches are case-sensitive and the longest matching name wins. InkLingo substitutes short codes and restores your preferred spelling after translation. If codes go missing, it translates the surrounding text separately. That can affect grammar. If a saved passage conflicts with a glossary spelling, the original reappears until you translate it again.
- Terms are stored with the imported book. Removing the book removes its glossary.

## Read aloud

Tap **Read aloud**. Select an installed Android speech engine and a downloaded offline voice, or open **Download offline voices**. Choose **Download**, then **Use model**. Voice files are checked against pinned SHA-256 hashes and stay on the device. Pick a voice that speaks the text language. For text files without language metadata, manually choosing the voice can help.

Set speed and pitch, then tap **Play from here**. You can read the original or an available translation. Narration highlights the active passage. Skip forward or back, pause, resume, or stop. Double-tap a word in either column of parallel text to start there. Long-press still selects text. Use the live slider from 0.5× to 2×. Changing speed or resuming can repeat the current word on Android engines that report ranges, or a short chunk on Piper and other engines. The optional sleep timer stops playback after 5–60 minutes. Playback advances into the next section and stops at the end of the book, when you exit the book, or when a requested translation is unavailable. Allow notifications to access pause, resume and stop outside the reader.

### Faster offline narration

Tap the current **Speed** label to show or hide the slider. The in-app neural voices prepare the next short clip while audio plays and keep one engine warm for up to 45 seconds after playback. Android system voices remain on demand.

Choose an installed in-app voice and turn on **Prepare chapter audio while playing** to generate ahead from your starting point. Playback starts with the first clip. Watch the clip counter, pause to suspend preparation or stop to cancel. On the next play with this option enabled, matching clips can be reused even after restart. Changing the words, starting offset, speaker or model can require new audio. Rate and pitch changes reuse the same recordings. The next chapter is processed when playback reaches it. There is no separate job to render an entire book unattended.

The estimate varies by voice, language and punctuation. The shared 256 MB private limit holds roughly 97 minutes of 22.05 kHz mono PCM. At the limit or with little free space the player switches to temporary clips. **Read aloud → Delete all prepared audio** clears saved recordings, including clips from removed books. These private audio files may contain sensitive material. They are excluded from exports and Android backups.

### English narration

In **Read aloud → Download offline voices**, try [Alba](https://huggingface.co/rhasspy/piper-voices/blob/main/en/en_GB/alba/medium/MODEL_CARD) (UK, 67 MB download) or [LibriTTS-R](https://huggingface.co/rhasspy/piper-voices/blob/main/en/en_US/libritts_r/medium/MODEL_CARD) (US, 82 MB). Allow at least 215 MB free per installation. Select **Use model**, then **Preview in English**. For LibriTTS-R, use the slider and ±1 buttons to audition speaker IDs 0–903. Quality varies. **Play from here** saves the setting. To remove a pack use **Delete** in the same list. Switch back to Android speech if the phone struggles.

These optional [sherpa-onnx conversions](https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models) use Piper with [eSpeak NG data](https://github.com/espeak-ng/espeak-ng) (GPL-3.0 or later). The model cards credit the [Alba dataset](https://datashare.ed.ac.uk/handle/10283/3270) and [LibriTTS-R by Koizumi et al.](https://www.openslr.org/141/) under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Review each model card before use. No packs are redistributed with InkLingo.

For an optional system engine, follow the [official Android guide](https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html). Check device compatibility and model terms first. Choose the English Kokoro or Piper Lessac engine APK for the appropriate CPU, configure the speaker in that app, then restart InkLingo and choose **Android** and the new engine under **Read aloud**. InkLingo lists voices reported as installed and offline. Only use trusted engines because they receive the text. The [external sherpa-onnx Android engine v2.0.4](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.4/android/SherpaOnnxTtsEngine/app/src/main/java/com/k2fsa/sherpa/onnx/tts/engine/TtsService.kt) writes spoken text to Android logs at INFO even offline. Use the in-app packs for sensitive reading. The external service uses its own configured speaker ID, accepts speed requests and provides no word timing. A double tap starts at the selected word, highlighting follows the paragraph, and resume can repeat a short chunk. Uninstall external engines in Android Settings.

The seven optional [MMS-TTS voices](https://huggingface.co/facebook/mms-tts-eng) cover English, French, German, Russian, Spanish, Thai and Ukrainian. They are [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) models for noncommercial use. The [ONNX conversions](https://huggingface.co/csukuangfj/vits-mms-eng) run locally with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), licensed under Apache 2.0. No voice weights ship inside the APK.

## Preview 8 transfer and recovery

On the Novels shelf choose **Export translations** and a private location. The unencrypted InkLingo/1 file can contain sensitive translated text, glossary names, reading positions and complete saved comic overlays for library titles. It excludes source files, settings, tokens, voices and model files. Keep the originals separately. Use your usual Mihon library backup for comic history and progress.

Import the identical EPUB or TXT first, close readers and finish or pause queues. Choose **Restore missing** and your trusted file. A different edition has a different file hash. Existing section files and glossaries win as a whole, including partial translations. A position at the very start can be restored. Select the same translation profile and reopen the book. Restore validates before writing. An interrupted write can leave some recovered records in place. Retry to add the rest. Limits are 2 MB per record, 128 MB of record data and 20,000 records. A failed export may leave an incomplete file, so use a new name and keep your last good copy.

For Qwen3 0.6B try two paragraphs. Larger groups get one attempt at a pair if labels are lost, then singles for that section. Pairs can improve context but a retry takes extra time. The local grouping budget remains 900 UTF-8 bytes apart from a single long paragraph. Keep one paragraph for the lowest retry risk.
