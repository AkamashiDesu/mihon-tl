package eu.kanade.tachiyomi.ui.reader.translation

import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

private val repoPattern = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]*/[A-Za-z0-9_-][A-Za-z0-9_.-]*")
private val revisionPattern = Regex("[a-f0-9]{40}")
private val digestPattern = Regex("[a-f0-9]{64}")
private val unsupported = Regex(
    """(?i)(?:^|[_. /-])(gpu|web|npu|mediatek|mt\d+|sm\d+|tensor|mac|embedding\w*|lora|vision.encoder)(?:[_. /-]|$)""",
)

private fun isCandidate(path: String) = path.endsWith(".litertlm", ignoreCase = true) &&
    path.length <= 256 && path.split('/').none { it.isBlank() || it == "." || it == ".." } &&
    path.none { it.isISOControl() || it == '\\' } && !unsupported.containsMatchIn(path)

@Serializable
internal data class LocalModel(
    val label: String,
    val ramGb: Int,
    val bytes: Long,
    val sha256: String,
    val repo: String,
    val revision: String,
    val filename: String,
) {
    init {
        require(repoPattern.matches(repo) && revisionPattern.matches(revision))
        require(isCandidate(filename) && digestPattern.matches(sha256))
        require(bytes > 0 && ramGb > 0)
    }

    // The first three IDs are already used by saved settings and translated chapters.
    val name get() = when (sha256) {
        SMALL.sha256 -> "SMALL"
        MEDIUM.sha256 -> "MEDIUM"
        LARGE.sha256 -> "LARGE"
        else -> sha256
    }

    val url get() = "https://huggingface.co/".toHttpUrl().newBuilder()
        .addPathSegments(repo)
        .addPathSegment("resolve")
        .addPathSegment(revision)
        .addPathSegments(filename)
        .build()

    companion object {
        fun validId(value: String) = value in setOf("SMALL", "MEDIUM", "LARGE") || digestPattern.matches(value)

        val SMALL = LocalModel(
            "Qwen3 0.6B",
            4,
            613722264,
            "c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108",
            "litert-community/Qwen3-0.6B",
            "8d42ab5f1db14cad987fac57aeb17d070f9e180d",
            "Qwen3-0.6B.litertlm",
        )
        val MEDIUM = LocalModel(
            "Qwen2.5 1.5B",
            6,
            1597922856,
            "c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e",
            "litert-community/Qwen2.5-1.5B-Instruct",
            "60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b",
            "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        )
        val LARGE = LocalModel(
            "Qwen3 4B",
            10,
            2272935936L,
            "4877b236f09c0b519958612afeb3c6fc6575c7ce56080d0d3a5406150e0ff9ce",
            "litert-community/Qwen3-4B",
            "69b011704fdc6859cee4413087e4b6487537afbc",
            "qwen3_4b_mixed_int4.litertlm",
        )
        val featured = listOf(
            SMALL,
            MEDIUM,
            LocalModel(
                "SmolLM3 3B · INT4",
                8,
                2008924160,
                "10a6262fd4eb5e30573c9e1002131135c93fdf38305f869dd9637c7b0d5fbc47",
                "litert-community/SmolLM3-3B",
                "be256c0e93b57a24e72eb2852693f23bcf01b2cc",
                "SmolLM3-3B_q4_block32_ekv4096_long_prompt_fix.litertlm",
            ),
            LARGE,
            LocalModel(
                "Gemma 4 E2B",
                10,
                2481831936L,
                "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415",
                "litert-community/gemma-4-E2B-it-litert-lm",
                "c6a1202a829ddd234650c1adaebfa7215c935c8b",
                "gemma-4-E2B-it.litertlm",
            ),
            LocalModel(
                "Phi-4 Mini Instruct",
                12,
                3910090752L,
                "7764d4deb53800578307be33039476b38a6c370fff71bedb3c0552563e23ab02",
                "litert-community/Phi-4-mini-instruct",
                "56afc01737f19f1b3fc9713be1f9cc859e4684b6",
                "Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            ),
            LocalModel(
                "Gemma 4 E2B · Uncensored MAX",
                10,
                2550041824L,
                "34738f7eb50d04ee123d23dcea0df0b49e074b555134101251685f9416f39bb9",
                "PeppX/gemma-4-e2b-uncensored-litertlm",
                "0adcc4e5497d0bd4202a7a6f2c72c00d1a0d4be9",
                "gemma-4-E2B-it-Uncensored-MAX.litertlm",
            ),
        )
    }
}

@Serializable
private data class ModelFile(val rfilename: String, val size: Long = 0, val lfs: Blob? = null)

@Serializable
private data class Blob(val sha256: String, val size: Long)

@Serializable
private data class Repository(
    val id: String,
    val sha: String = "",
    val gated: JsonPrimitive? = null,
    val siblings: List<ModelFile> = emptyList(),
) {
    val available get() = repoPattern.matches(id) && gated?.content == "false" &&
        siblings.any { isCandidate(it.rfilename) }
}

internal object ModelCatalog {
    private val json = Json { ignoreUnknownKeys = true }
    private val api = "https://huggingface.co/api/models".toHttpUrl()

    internal fun repositories(body: String) = json.decodeFromString<List<Repository>>(body)
        .filter { it.available }.map { it.id }

    internal fun models(body: String, repo: String): List<LocalModel> {
        val data = json.decodeFromString<Repository>(body)
        if (data.id != repo || !data.available || !revisionPattern.matches(data.sha)) return emptyList()
        return data.siblings.mapNotNull { file ->
            val blob = file.lfs ?: return@mapNotNull null
            if (!isCandidate(file.rfilename) || !digestPattern.matches(blob.sha256)) return@mapNotNull null
            if (file.size != blob.size || blob.size !in 1..32_000_000_000L) return@mapNotNull null
            LocalModel.featured.find { it.sha256 == blob.sha256 } ?: LocalModel(
                label = "${repo.substringAfter('/')} · ${file.rfilename.removeSuffix(".litertlm")}",
                ramGb = maxOf(4, 2 + ((file.size + 399_999_999) / 400_000_000).toInt()),
                bytes = file.size,
                sha256 = blob.sha256,
                repo = data.id,
                revision = data.sha,
                filename = file.rfilename,
            )
        }.distinctBy { it.sha256 }
    }

    private suspend fun get(request: Request): String = translationClient.newCall(request).awaitSuccess().use {
        val source = it.body.source()
        check(!source.request(4_000_001))
        source.readUtf8()
    }

    suspend fun search(query: String): List<String> = withContext(Dispatchers.IO) {
        val term = query.trim()
        if (repoPattern.matches(term)) return@withContext listOf(term)
        // Some community authors only mention the format in the repository name.
        listOf("litert-lm", "litertlm", null).map { tag ->
            async {
                val url = api.newBuilder()
                    .addQueryParameter("sort", "downloads")
                    .addQueryParameter("limit", "40")
                    .addQueryParameter("expand[]", "siblings")
                    .addQueryParameter("expand[]", "gated")
                if (tag != null) url.addQueryParameter("filter", tag)
                val search = if (tag == null && !term.contains("litert", true)) "$term litertlm".trim() else term
                if (search.isNotEmpty()) url.addQueryParameter("search", search)
                try {
                    repositories(get(Request.Builder().url(url.build()).build()))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull().also { check(it.isNotEmpty()) }.flatten().distinct()
    }

    suspend fun files(repo: String): List<LocalModel> = withContext(Dispatchers.IO) {
        require(repoPattern.matches(repo))
        val url = api.newBuilder().addPathSegments(repo).addQueryParameter("blobs", "true").build()
        models(get(Request.Builder().url(url).build()), repo)
    }
}
