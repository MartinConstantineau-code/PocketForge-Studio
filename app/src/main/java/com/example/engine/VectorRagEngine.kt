package com.example.engine

import com.example.data.local.VectorChunkEntity
import kotlin.math.sqrt

data class RagSearchHit(
    val chunkId: Long,
    val documentId: Long,
    val documentTitle: String,
    val collection: String,
    val text: String,
    val score: Float
)

/**
 * Pure on-device Vector Embedding & Semantic Retrieval Engine (100% Offline).
 *
 * Uses deterministic 128-dimensional signed feature-hashing over normalized word unigrams,
 * word bigrams, and character trigrams with L2 unit-sphere normalization and exact cosine similarity.
 * Works offline with sub-millisecond latency and zero cloud dependencies.
 */
class VectorRagEngine {

    companion object {
        const val DIMENSIONS = 128
    }

    fun chunkDocument(
        text: String,
        chunkSizeChars: Int = 280,
        overlapChars: Int = 45
    ): List<String> {
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= chunkSizeChars) return listOf(cleaned)

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < cleaned.length) {
            val end = (start + chunkSizeChars).coerceAtMost(cleaned.length)
            var sliceEnd = end
            if (end < cleaned.length) {
                val lastSpace = cleaned.lastIndexOf(' ', end)
                if (lastSpace > start + (chunkSizeChars / 2)) {
                    sliceEnd = lastSpace
                }
            }
            val chunk = cleaned.substring(start, sliceEnd).trim()
            if (chunk.isNotEmpty()) chunks.add(chunk)
            if (sliceEnd >= cleaned.length) break
            start = (sliceEnd - overlapChars).coerceAtLeast(start + 1)
        }
        return chunks
    }

    fun embed(text: String): FloatArray {
        val vector = FloatArray(DIMENSIONS)
        val normalized = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFC)
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s_-]"""), " ")
        val tokens = normalized.split(Regex("\\s+")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return vector

        // Word unigrams (strongest semantic weight)
        for (token in tokens) {
            accumulateFeature(vector, "w:$token", 2.0f)
            // Character trigrams for morphological / typo resilience
            if (token.length >= 3) {
                for (i in 0..(token.length - 3)) {
                    accumulateFeature(vector, "c:${token.substring(i, i + 3)}", 0.7f)
                }
            }
        }

        // Word bigrams for phrase fidelity
        for (i in 0 until tokens.size - 1) {
            accumulateFeature(vector, "b:${tokens[i]}_${tokens[i + 1]}", 1.4f)
        }

        // L2 normalize onto unit sphere
        var normSq = 0.0f
        for (v in vector) normSq += v * v
        val norm = sqrt(normSq)
        if (norm > 1e-6f) {
            for (i in vector.indices) vector[i] /= norm
        }
        return vector
    }

    fun serializeVector(vec: FloatArray): String =
        vec.joinToString(",") { "%.4f".format(java.util.Locale.US, it) }

    fun deserializeVector(csv: String): FloatArray {
        val parts = csv.split(",")
        val out = FloatArray(DIMENSIONS)
        for (i in 0 until minOf(parts.size, DIMENSIONS)) {
            out[i] = parts[i].toFloatOrNull() ?: 0f
        }
        return out
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        val len = minOf(a.size, b.size)
        for (i in 0 until len) dot += a[i] * b[i]
        return dot.coerceIn(-1f, 1f)
    }

    fun searchTopK(
        query: String,
        chunks: List<VectorChunkEntity>,
        topK: Int = 5
    ): List<RagSearchHit> {
        if (query.isBlank() || chunks.isEmpty()) return emptyList()
        val queryVec = embed(query)
        if (topK <= 0) return emptyList()
        val best = java.util.PriorityQueue<RagSearchHit>(compareBy { it.score })
        for (chunk in chunks) {
            val vec = deserializeVector(chunk.embeddingCsv)
            val sim = cosineSimilarity(queryVec, vec)
            val hit = RagSearchHit(
                chunkId = chunk.id,
                documentId = chunk.documentId,
                documentTitle = chunk.documentTitle,
                collection = chunk.collection,
                text = chunk.text,
                score = sim.coerceAtLeast(0f)
            )
            if (best.size < topK || hit.score > best.peek()!!.score) {
                if (best.size == topK) best.remove()
                best.add(hit)
            }
        }
        return best.sortedByDescending { it.score }
    }

    private fun accumulateFeature(vec: FloatArray, feature: String, weight: Float) {
        val h1 = fnv1a32(feature)
        val bucket = (h1 and 0x7FFFFFFF) % DIMENSIONS
        val sign = if (((h1 ushr 16) and 1) == 0) 1.0f else -1.0f
        vec[bucket] += sign * weight
    }

    private fun fnv1a32(str: String): Int {
        var hash = 0x811c9dc5.toInt()
        for (ch in str) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }
}
