# Reading novels in InkLingo

Tap the book icon in the **Library** toolbar, or choose **More → Novels**. Tap **Import book** and choose a file in the Android picker.

- EPUB imports follow the spine in the book. InkLingo extracts text from unencrypted HTML and XHTML chapters. Image-only comics belong in the comic reader. The novel reader does not reproduce page artwork, embedded fonts, scripts or complex layouts.
- Plain text supports UTF-8, or UTF-16 with a byte order mark. The reader recognizes common chapter headings. In either format it divides very long chapters into smaller sections.
- The file limit is 128 MiB for EPUB or 24 MiB for text. Decompressed EPUB content, individual chapters and total text also have limits to protect memory.
- The shelf, text, saved translations and downloaded voices are private to this installation and excluded from Android backups. Keep the original files. Removing a book deletes its imported copy and translations, leaving the original intact.

Tap the section title for the contents list. Use the arrows to change sections. **Reading style** adjusts text size, line spacing, serif type, and paper color. The reader saves the current passage when you scroll.

## Translation

Tap **Translate** to choose languages, a primary engine and an optional fallback. The first time, novel settings start with the [comic translation settings](TRANSLATION.md). After saving, novels keep their own preferences. Both readers share installed AI models. Novel translation uses the extracted text directly and skips image recognition.

- **As I read** translates the visible passage and up to seven more passages. It waits for you to scroll before doing more work. This is a good starting point for local AI.
- **Entire section** starts from your reading position and then finishes any missing earlier passages. Keep the section open. **Stop** keeps completed work.
- **Original**, **Translated** and **Bilingual** switch views instantly. Pending passages still show the original text. Reopening a book restores completed passages for your saved translation settings. A different language, model, style or prompt creates a separate translation.

A local engine keeps prose on the device. Online engines and online fallbacks receive the passages they translate and may bill for use. Choose an explicit source language for mixed-language books or if detection gets it wrong.

## Read aloud

Tap **Read aloud**. Select an installed Android speech engine and a downloaded offline voice, or open **Hugging Face voices**. Choose **Download**, then **Use model**. Voice files are checked against pinned SHA-256 hashes and stay on the device. Pick a voice that speaks the text language. For text files without language metadata, manually choosing the voice can help.

Set speed and pitch, then tap **Play from here**. You can read the original or an available translation. Narration highlights the active passage. Skip forward or back, pause, resume, or stop. Resume restarts the current passage. The optional sleep timer stops playback after 5–60 minutes. Playback stops at the end of a section, when you exit the book, or when a requested translation is unavailable. Allow notifications to access pause, resume and stop outside the reader.

The seven optional [MMS-TTS voices](https://huggingface.co/facebook/mms-tts-eng) cover English, French, German, Russian, Spanish, Thai and Ukrainian. They are [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) models for noncommercial use. The [ONNX conversions](https://huggingface.co/csukuangfj/vits-mms-eng) run locally with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), licensed under Apache 2.0. No voice weights ship inside the APK.
