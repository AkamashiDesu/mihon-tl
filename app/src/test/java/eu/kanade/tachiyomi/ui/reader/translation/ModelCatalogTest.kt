package eu.kanade.tachiyomi.ui.reader.translation

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

class ModelCatalogTest {
    private val revision = "a".repeat(40)
    private val hash = "b".repeat(64)
    private val repo = "sample/Comic-3B"

    private fun repository(file: String, digest: String = hash) = """
        {
          "id": "$repo", "gated": false, "sha": "$revision", "downloads": 30,
          "siblings": [
            {"rfilename": "README.md"},
            {"rfilename": "$file", "size": 1800000000, "lfs": {"sha256": "$digest", "size": 1800000000}}
          ]
        }
    """.trimIndent()

    @Test
    fun `search excludes gated repositories and unsupported files`() {
        val supported = repository("model.litertlm")
        val items = listOf(
            supported,
            supported.replace("false", "\"auto\""),
            supported.replace(repo, "../repo"),
            repository("model.gguf"),
            repository("model_gpu.litertlm"),
            repository("npu/model.litertlm"),
            repository("embeddinggemma.litertlm"),
            repository("../model.litertlm"),
        )
        ModelCatalog.repositories(items.joinToString(prefix = "[", postfix = "]")) shouldBe listOf(repo)
    }

    @Test
    fun `a public model keeps its pinned revision and file identity after restart`() {
        val model = ModelCatalog.models(repository("int4/a b.litertlm"), repo).single()
        model.name shouldBe hash
        model.bytes shouldBe 1_800_000_000
        model.url.toString() shouldBe "https://huggingface.co/$repo/resolve/$revision/int4/a%20b.litertlm"
        Json.decodeFromString<LocalModel>(Json.encodeToString(model)) shouldBe model
        TranslationOptions(localModel = model.name).configured(Provider.LOCAL) shouldBe true
    }

    @Test
    fun `missing or inconsistent metadata never produces an installable file`() {
        val model = repository("q.litertlm")
        listOf(
            model.replace(repo, "other/repo"),
            model.replace(revision, "main"),
            model.replace(hash, "bad hash"),
            model.replaceFirst("1800000000", "123"),
            model.replace("false", "true"),
        ).forEach { ModelCatalog.models(it, repo) shouldBe emptyList() }
    }

    @Test
    fun `featured models preserve saved IDs and have unique checksums`() {
        LocalModel.featured.map { it.sha256 }.distinct().size shouldBe LocalModel.featured.size
        for (model in LocalModel.featured) {
            ModelCatalog.models(repository("copy.litertlm", model.sha256), repo).single() shouldBe model
            LocalModel.validId(model.name) shouldBe true
        }
        LocalModel.SMALL.name shouldBe "SMALL"
        LocalModel.MEDIUM.name shouldBe "MEDIUM"
        LocalModel.LARGE.name shouldBe "LARGE"
        LocalModel.validId("../a") shouldBe false
    }

    @Test
    fun `sampling affects only translations using a local model`() {
        val options = TranslationOptions(localModel = "SMALL")
        val precise = options.copy(localStyle = LocalStyle.PRECISE)
        options.profile() shouldBe precise.profile()
        options.copy(fallback = Provider.LOCAL).profile() shouldNotBe precise.copy(fallback = Provider.LOCAL).profile()
    }
}
