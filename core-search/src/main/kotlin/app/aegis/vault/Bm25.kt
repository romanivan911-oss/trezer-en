package app.aegis.vault

import kotlin.math.ln

data class SearchHit(
    val docId: String,
    val name: String,
    val score: Double,
    val snippet: String
)

class Bm25Index(
    private val k1: Double = 1.5,
    private val b: Double = 0.75
) {
    private data class IndexedDoc(
        val id: String,
        val name: String,
        val text: String,
        val length: Int
    )

    private val docs = ArrayList<IndexedDoc>()
    private val postings = HashMap<String, MutableMap<Int, Int>>()
    private var avgDocLen: Double = 0.0

    fun docCount(): Int = docs.size
    fun termCount(): Int = postings.size

    fun build(documents: List<FileDoc>) {
        clear()
        if (documents.isEmpty()) return

        var totalTokens = 0L
        for ((docIdx, doc) in documents.withIndex()) {
            val nameTokens = tokenize(doc.name)
            val bodyTokens = tokenize(doc.text)
            // Document title has 2x term-frequency weight
            val allTokens = ArrayList<String>(nameTokens.size * 2 + bodyTokens.size).apply {
                addAll(nameTokens)
                addAll(nameTokens)
                addAll(bodyTokens)
            }
            docs.add(IndexedDoc(doc.id, doc.name, doc.text, allTokens.size))
            totalTokens += allTokens.size

            for (stem in allTokens) {
                val docMap = postings.getOrPut(stem) { HashMap() }
                docMap[docIdx] = (docMap[docIdx] ?: 0) + 1
            }
        }
        avgDocLen = if (docs.isEmpty()) 0.0 else totalTokens.toDouble() / docs.size.toDouble()
    }

    fun query(rawQuery: String, limit: Int = 20): List<SearchHit> {
        if (docs.isEmpty() || limit <= 0) return emptyList()
        val queryStems = tokenize(rawQuery).distinct()
        if (queryStems.isEmpty()) return emptyList()

        val nDocs = docs.size.toDouble()
        val scores = DoubleArray(docs.size)

        for (stem in queryStems) {
            val docFreqMap = postings[stem] ?: continue
            val df = docFreqMap.size.toDouble()
            val idf = ln(1.0 + (nDocs - df + 0.5) / (df + 0.5))

            for ((docIdx, tfInt) in docFreqMap) {
                val tf = tfInt.toDouble()
                val docLen = docs[docIdx].length.toDouble()
                val norm = if (avgDocLen > 0.0) (1.0 - b + b * (docLen / avgDocLen)) else 1.0
                val denom = tf + k1 * norm
                if (denom > 0.0) {
                    scores[docIdx] += idf * ((tf * (k1 + 1.0)) / denom)
                }
            }
        }

        val hits = ArrayList<SearchHit>()
        for (i in docs.indices) {
            if (scores[i] > 0.0) {
                val d = docs[i]
                hits.add(SearchHit(d.id, d.name, scores[i], buildSnippet(d.text, rawQuery)))
            }
        }
        hits.sortByDescending { it.score }
        return if (hits.size <= limit) hits else hits.subList(0, limit)
    }

    fun clear() {
        docs.clear()
        postings.clear()
        avgDocLen = 0.0
    }

    private fun tokenize(input: String): List<String> {
        if (input.isEmpty()) return emptyList()
        val tokens = ArrayList<String>()
        val buf = StringBuilder()
        for (ch in input) {
            if (ch.isLetterOrDigit()) {
                buf.append(ch.lowercaseChar())
            } else if (buf.isNotEmpty()) {
                val stem = EnStemmer.stem(buf.toString())
                if (stem.isNotEmpty()) tokens.add(stem)
                buf.setLength(0)
            }
        }
        if (buf.isNotEmpty()) {
            val stem = EnStemmer.stem(buf.toString())
            if (stem.isNotEmpty()) tokens.add(stem)
        }
        return tokens
    }

    private fun buildSnippet(text: String, rawQuery: String): String {
        if (text.isEmpty()) return ""
        val firstWord = rawQuery.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
        val stem = if (firstWord.length >= 3) EnStemmer.stem(firstWord) else firstWord
        val idx = if (stem.isNotEmpty()) text.lowercase().indexOf(stem) else -1
        if (idx < 0) return text.take(80).replace('\n', ' ')
        val start = (idx - 20).coerceAtLeast(0)
        val end = (idx + 60).coerceAtMost(text.length)
        return text.substring(start, end).replace('\n', ' ')
    }
}
