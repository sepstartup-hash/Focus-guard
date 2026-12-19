package com.example.api

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

@Serializable
data class AiReviewResult(
    val approved: Boolean,
    val feedback: String
)

class AiReviewService {
    suspend fun reviewEssay(essay: String): AiReviewResult = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        val prompt = """
            You are a strict accountability partner. The user is trying to unlock their short-form content blocker (which blocks YouTube Shorts, IG Reels, etc.).
            They must provide a genuine, well-reasoned essay of at least 500 words explaining why they absolutely need access right now.
            
            Evaluate the following essay.
            Criteria for rejection:
            - Under 500 words (strictly count the words).
            - Low effort, repetitive, or copy-pasted nonsense.
            - "I just want a break", "I'm bored", or similar weak excuses.
            - Looks AI-generated or unnatural.
            
            Criteria for approval:
            - Genuine educational need, professional emergency, or a highly specific and reasonable justification that sounds uniquely human and thought-out.
            
            Return JSON only: {"approved": true/false, "feedback": "Short feedback explaining your decision"}
            
            User's essay:
            \"\"\"
            $essay
            \"\"\"
        """.trimIndent()

        val request = GenerateContentRequest(
            contents = listOf(Content(parts = listOf(Part(text = prompt))))
        )

        try {
            val response = RetrofitClient.service.generateContent(apiKey, request)
            val text = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text ?: ""
            // Parse JSON from text
            try {
                val jsonStr = text.substringAfter("{").substringBeforeLast("}")
                val cleanJson = "{$jsonStr}"
                Json { ignoreUnknownKeys = true }.decodeFromString<AiReviewResult>(cleanJson)
            } catch (e: Exception) {
                AiReviewResult(false, "Failed to parse AI response. Try again.")
            }
        } catch (e: Exception) {
            AiReviewResult(false, "Network error checking AI: ${e.message}")
        }
    }
}
