package com.chenzixin.wrongbook.data.bank

import com.chenzixin.wrongbook.core.WbResult
import com.chenzixin.wrongbook.data.local.entity.QuestionEntity
import com.chenzixin.wrongbook.data.repository.QuestionRepository
import com.chenzixin.wrongbook.data.repository.TagRepository
import com.chenzixin.wrongbook.di.IoDispatcher
import com.chenzixin.wrongbook.domain.bank.BankJsonParser
import com.chenzixin.wrongbook.domain.bank.BankSources
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 把外部题库 JSON 导入成本地错题。
 *
 * 三个刻意的设计：
 * 1. **按题干去重**：同一个数据集反复导入不会翻倍（比对已有题的归一化题干）；
 * 2. **一次最多 2000 道**：EduData 有 9.8 万题，整包导入会卡死列表和导入事务；
 * 3. **来源写进 source 字段**（`BANK:<id>`），以后想批量清理按来源删就行。
 */
@Singleton
class BankImporter @Inject constructor(
    private val questionRepo: QuestionRepository,
    private val tagRepo: TagRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
) {

    data class Result(
        val imported: Int,
        val skipped: Int,
        val tagsCreated: Int,
        val truncated: Boolean,
    )

    suspend fun import(
        json: String,
        sourceId: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): WbResult<Result> = withContext(io) {
        val source = BankSources.byId(sourceId)
        val parsed = BankJsonParser.parse(json)
        if (parsed.isEmpty()) {
            return@withContext WbResult.Err(
                "没解析出题目：这个文件可能不是 JSON，或字段名不在支持范围内（question/stem/题干…）",
            )
        }

        val existing = runCatching {
            questionRepo.observeAll().first()
                .map { normalize(it.question.refinedText ?: it.question.rawOcrText) }
                .filter { it.isNotEmpty() }
                .toHashSet()
        }.getOrDefault(HashSet())

        val tagCache = HashMap<String, Long>()
        var tagsCreated = 0
        var imported = 0
        var skipped = 0
        val items = parsed.take(MAX_IMPORT)
        val truncated = parsed.size > MAX_IMPORT

        items.forEachIndexed { index, item ->
            val key = normalize(item.fullStem)
            if (key.isEmpty() || !existing.add(key)) {
                skipped++
                return@forEachIndexed
            }

            val tagIds = buildList {
                listOfNotNull(
                    item.subject.takeIf { it.isNotBlank() },
                    item.point.takeIf { it.isNotBlank() },
                ).forEach { name ->
                    val clean = name.take(24)
                    val id = tagCache[clean] ?: run {
                        val created = runCatching {
                            tagRepo.create(name = clean, isFolder = false, parentId = null)
                        }.getOrNull()
                        val tagId = (created as? WbResult.Ok)?.value
                        if (tagId != null) {
                            tagsCreated++
                            tagCache[clean] = tagId
                        }
                        tagId
                    }
                    if (id != null) add(id)
                }
            }

            val now = System.currentTimeMillis()
            val added = runCatching {
                questionRepo.add(
                    QuestionEntity(
                        imagePath = "",
                        thumbPath = "",
                        rawOcrText = item.stem.take(4000),
                        refinedText = item.fullStem.take(4000),
                        answer = item.answer.take(2000).ifBlank { null },
                        analysis = item.analysis.take(4000).ifBlank { null },
                        subject = item.subject.take(20).ifBlank { null },
                        source = "BANK:$sourceId",
                        createdAt = now + index,
                        updatedAt = now + index,
                    ),
                    tagIds = tagIds,
                )
            }.getOrNull()
            if ((added as? WbResult.Ok)?.value != null) imported++ else skipped++
            onProgress(index + 1, items.size)
        }

        if (imported == 0) {
            return@withContext WbResult.Err(
                "全部 ${items.size} 道题都已存在（按题干去重），没有新增",
            )
        }
        WbResult.Ok(Result(imported, skipped, tagsCreated, truncated))
    }

    /** 去重用的归一化：去掉空白与标点，只留字母数字与汉字。 */
    private fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }.take(400)

    private companion object {
        const val MAX_IMPORT = 2000
    }
}
